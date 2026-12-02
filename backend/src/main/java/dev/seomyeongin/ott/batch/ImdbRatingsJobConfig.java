package dev.seomyeongin.ott.batch;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.batch.infrastructure.item.file.mapping.FieldSetMapper;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.source.imdb.ImdbDatasetDownloader;
import dev.seomyeongin.ott.source.imdb.ImdbEpisode;
import dev.seomyeongin.ott.source.imdb.ImdbRating;

/**
 * IMDb 평점 잡:
 * <ol>
 *   <li>데이터셋 두 개 다운로드 (평점, 에피소드→시리즈 매핑)</li>
 *   <li>에피소드 매핑 중 우리 드라마의 것만 imdb_episode에 다시 채움</li>
 *   <li>평점 약 150만 줄을 청크로 읽어 우리 작품 평점(rating_raw)과 에피소드 평점(imdb_episode) 반영</li>
 *   <li>에피소드 평점을 시즌별로 모아 title_season에 반영</li>
 * </ol>
 * IMDb 데이터셋은 비상업용이라 상업 모드(ott.commercial-mode=true)에서는 잡 자체가 등록되지 않는다.
 */
@Configuration
@ConditionalOnExpression("${ott.imdb.enabled:true} and !${ott.commercial-mode:false}")
public class ImdbRatingsJobConfig {

    public static final String JOB_NAME = "imdbRatingsJob";
    private static final Logger log = LoggerFactory.getLogger(ImdbRatingsJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final ImdbDatasetDownloader downloader;

    public ImdbRatingsJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            ImdbDatasetDownloader downloader) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.downloader = downloader;
    }

    @Bean
    Job imdbRatingsJob(Step imdbDownloadStep, Step imdbEpisodeResetStep, Step imdbEpisodeImportStep,
            Step imdbImportStep, Step imdbSeasonAggregateStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(imdbDownloadStep)
                .next(imdbEpisodeResetStep)
                .next(imdbEpisodeImportStep)
                .next(imdbImportStep)
                .next(imdbSeasonAggregateStep)
                .build();
    }

    @Bean
    Step imdbDownloadStep() {
        return new StepBuilder("imdbDownloadStep", jobRepository).tasklet((contribution, ctx) -> {
            downloader.downloadRatings();
            downloader.downloadEpisodes();
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

    // ---- 에피소드 매핑

    @Bean
    Step imdbEpisodeResetStep() {
        return SqlStep.of("imdbEpisodeResetStep", "delete from imdb_episode", jobRepository, txManager, jdbc);
    }

    @Bean
    Step imdbEpisodeImportStep(FlatFileItemReader<ImdbEpisode> imdbEpisodesReader,
            KnownSeriesEpisodeFilter knownSeriesEpisodeFilter) {
        return new StepBuilder("imdbEpisodeImportStep", jobRepository)
                .<ImdbEpisode, ImdbEpisode>chunk(5000)
                .transactionManager(txManager)
                .reader(imdbEpisodesReader)
                .processor(knownSeriesEpisodeFilter)
                .writer(chunk -> jdbc.batchUpdate("""
                        insert into imdb_episode (tconst, parent_tconst, season_number, episode_number)
                        values (?, ?, ?, ?) on conflict (tconst) do nothing
                        """, chunk.getItems(), chunk.size(), (ps, e) -> {
                            ps.setString(1, e.tconst());
                            ps.setString(2, e.parentTconst());
                            ps.setInt(3, e.seasonNumber());
                            ps.setObject(4, e.episodeNumber());
                        }))
                .build();
    }

    @Bean
    @StepScope
    FlatFileItemReader<ImdbEpisode> imdbEpisodesReader() {
        return gzipTsvReader("imdbEpisodesReader", downloader.episodesFile(),
                new String[] { "tconst", "parentTconst", "seasonNumber", "episodeNumber" },
                fs -> new ImdbEpisode(fs.readString(0), fs.readString(1), intOrNull(fs.readString(2)),
                        intOrNull(fs.readString(3))));
    }

    @Bean
    @StepScope
    KnownSeriesEpisodeFilter knownSeriesEpisodeFilter() {
        return new KnownSeriesEpisodeFilter(new HashSet<>(jdbc.queryForList(
                "select imdb_id from title where type = 'TV' and imdb_id is not null", String.class)));
    }

    private static Integer intOrNull(String s) {
        return s == null || s.isEmpty() || s.equals("\\N") ? null : Integer.valueOf(s);
    }

    // ---- 평점

    @Bean
    Step imdbImportStep(FlatFileItemReader<ImdbRating> imdbRatingsReader,
            KnownImdbIdFilter knownImdbIdFilter) {
        return new StepBuilder("imdbImportStep", jobRepository)
                .<ImdbRating, ImdbRating>chunk(2000)
                .transactionManager(txManager)
                .reader(imdbRatingsReader)
                .processor(knownImdbIdFilter)
                .writer(imdbRatingsWriter())
                .build();
    }

    /** gzip을 풀면서 TSV를 한 줄씩 읽는다 (파일 전체를 메모리에 올리지 않음). 읽은 위치를 저장해 재시작 가능. */
    @Bean
    @StepScope
    FlatFileItemReader<ImdbRating> imdbRatingsReader() {
        return gzipTsvReader("imdbRatingsReader", downloader.ratingsFile(),
                new String[] { "tconst", "averageRating", "numVotes" },
                fs -> new ImdbRating(fs.readString(0), fs.readDouble(1), fs.readInt(2)));
    }

    private static <T> FlatFileItemReader<T> gzipTsvReader(String name, java.nio.file.Path file, String[] columns,
            FieldSetMapper<T> mapper) {
        return new FlatFileItemReaderBuilder<T>()
                .name(name)
                .resource(new FileSystemResource(file))
                .bufferedReaderFactory((resource, encoding) -> new BufferedReader(
                        new InputStreamReader(new GZIPInputStream(resource.getInputStream()), encoding)))
                .linesToSkip(1)   // 헤더
                .delimited().delimiter("\t").quoteCharacter('\0')
                .names(columns)
                .fieldSetMapper(mapper)
                .build();
    }

    /** 우리 작품 · 우리 드라마 에피소드의 IMDb ID만 통과시킨다 (나머지 수백만 건은 null을 돌려 걸러냄). */
    @Bean
    @StepScope
    KnownImdbIdFilter knownImdbIdFilter() {
        Set<String> known = new HashSet<>(
                jdbc.queryForList("select imdb_id from title where imdb_id is not null", String.class));
        int titles = known.size();
        known.addAll(jdbc.queryForList("select tconst from imdb_episode", String.class));
        log.info("IMDb ID: 작품 {}건, 에피소드 {}건", titles, known.size() - titles);
        return new KnownImdbIdFilter(known);
    }

    /** 같은 ID가 작품이면 첫 문장이, 에피소드면 둘째 문장이 반영된다 (해당 없는 쪽은 0행). */
    private ItemWriter<ImdbRating> imdbRatingsWriter() {
        return chunk -> {
            jdbc.batchUpdate("update imdb_episode set rating = ?, votes = ? where tconst = ?",
                    chunk.getItems(), chunk.size(), (ps, r) -> {
                        ps.setDouble(1, r.averageRating());
                        ps.setInt(2, r.numVotes());
                        ps.setString(3, r.imdbId());
                    });
            jdbc.batchUpdate("""
                insert into rating_raw (title_id, source, score, vote_count, fetched_at)
                select id, 'IMDB', ?, ?, now() from title where imdb_id = ?
                on conflict (title_id, source) do update
                    set score = excluded.score, vote_count = excluded.vote_count, fetched_at = now()
                """, chunk.getItems(), chunk.size(), (ps, r) -> {
                    ps.setDouble(1, r.averageRating());
                    ps.setInt(2, r.numVotes());
                    ps.setString(3, r.imdbId());
                });
        };
    }

    // ---- 시즌 집계

    /**
     * 에피소드 평점을 시즌별로 단순 평균한다 (투표 가중이면 피날레 같은 화제 회차에 끌려간다).
     * IMDb 칸만 다시 계산하고, TMDB 칸이 없고 IMDb 집계도 사라진 시즌 행은 지운다.
     */
    @Bean
    Step imdbSeasonAggregateStep() {
        return SqlStep.of("imdbSeasonAggregateStep", """
                update title_season
                set imdb_score = null, imdb_votes = null, imdb_rated_episodes = null, imdb_updated_at = null
                where imdb_updated_at is not null;

                insert into title_season (title_id, season_number, imdb_score, imdb_votes, imdb_rated_episodes,
                                          imdb_updated_at)
                select t.id, e.season_number, round(avg(e.rating), 2), sum(e.votes), count(*), now()
                from imdb_episode e
                join title t on t.imdb_id = e.parent_tconst and t.type = 'TV'
                where e.votes > 0
                group by t.id, e.season_number
                on conflict (title_id, season_number) do update set
                    imdb_score = excluded.imdb_score, imdb_votes = excluded.imdb_votes,
                    imdb_rated_episodes = excluded.imdb_rated_episodes, imdb_updated_at = now();

                delete from title_season where tmdb_updated_at is null and imdb_updated_at is null;
                """, jobRepository, txManager, jdbc);
    }
}
