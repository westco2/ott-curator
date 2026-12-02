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
import dev.seomyeongin.ott.source.imdb.ImdbRating;

/**
 * IMDb 평점 잡: 데이터셋 다운로드 → 약 150만 줄을 청크로 읽어 우리 DB에 있는 작품만 평점 반영.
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
    Job imdbRatingsJob(Step imdbDownloadStep, Step imdbImportStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(imdbDownloadStep)
                .next(imdbImportStep)
                .build();
    }

    @Bean
    Step imdbDownloadStep() {
        return new StepBuilder("imdbDownloadStep", jobRepository).tasklet((contribution, ctx) -> {
            downloader.downloadRatings();
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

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
        return new FlatFileItemReaderBuilder<ImdbRating>()
                .name("imdbRatingsReader")
                .resource(new FileSystemResource(downloader.ratingsFile()))
                .bufferedReaderFactory((resource, encoding) -> new BufferedReader(
                        new InputStreamReader(new GZIPInputStream(resource.getInputStream()), encoding)))
                .linesToSkip(1)   // 헤더: tconst averageRating numVotes
                .delimited().delimiter("\t").quoteCharacter('\0')
                .names("tconst", "averageRating", "numVotes")
                .fieldSetMapper(fs -> new ImdbRating(fs.readString(0), fs.readDouble(1), fs.readInt(2)))
                .build();
    }

    /** 우리 DB에 있는 imdb_id만 통과시킨다 (나머지 수백만 건은 null을 돌려 걸러냄). */
    @Bean
    @StepScope
    KnownImdbIdFilter knownImdbIdFilter() {
        Set<String> known = new HashSet<>(
                jdbc.queryForList("select imdb_id from title where imdb_id is not null", String.class));
        log.info("IMDb ID가 있는 작품 {}건", known.size());
        return new KnownImdbIdFilter(known);
    }

    private ItemWriter<ImdbRating> imdbRatingsWriter() {
        return chunk -> jdbc.batchUpdate("""
                insert into rating_raw (title_id, source, score, vote_count, fetched_at)
                select id, 'IMDB', ?, ?, now() from title where imdb_id = ?
                on conflict (title_id, source) do update
                    set score = excluded.score, vote_count = excluded.vote_count, fetched_at = now()
                """, chunk.getItems(), chunk.size(), (ps, r) -> {
                    ps.setDouble(1, r.averageRating());
                    ps.setInt(2, r.numVotes());
                    ps.setString(3, r.imdbId());
                });
    }
}
