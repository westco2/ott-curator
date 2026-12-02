package dev.seomyeongin.ott.batch;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.netflix.NetflixTop10Client;
import dev.seomyeongin.ott.source.netflix.NetflixTop10Client.Entry;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverItem;

/**
 * 넷플릭스 한국 주간 TOP 10.
 * 1) 공식 파일에서 최근 주들을 받아 저장 2) 영어 제목을 TMDB에서 검색해 작품과 연결.
 * 검색 결과 중 우리 DB에 있고 넷플릭스에서 볼 수 있는 작품만 고른다.
 */
@Configuration
public class NetflixTop10JobConfig {

    public static final String JOB_NAME = "netflixTop10Job";
    static final String COUNTRY = "KR";
    static final int WEEKS = 8;
    static final int NETFLIX_PROVIDER_ID = 8;
    private static final Logger log = LoggerFactory.getLogger(NetflixTop10JobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final NetflixTop10Client netflix;
    private final TmdbClient tmdb;

    public NetflixTop10JobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            NetflixTop10Client netflix, TmdbClient tmdb) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.netflix = netflix;
        this.tmdb = tmdb;
    }

    @Bean
    Job netflixTop10Job(Step netflixTop10ImportStep, Step netflixTop10MatchStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(netflixTop10ImportStep).next(netflixTop10MatchStep).build();
    }

    @Bean
    Step netflixTop10ImportStep() {
        return new StepBuilder("netflixTop10ImportStep", jobRepository).tasklet((contribution, ctx) -> {
            List<Entry> entries = netflix.fetch(COUNTRY, WEEKS);
            if (entries.isEmpty()) {
                throw new IllegalStateException("넷플릭스 TOP 10에 " + COUNTRY + " 데이터가 없습니다");
            }
            jdbc.update("delete from netflix_top10");
            jdbc.batchUpdate("""
                    insert into netflix_top10 (week, category, rank, show_title, season_title, weeks_in_top10)
                    values (?, ?, ?, ?, ?, ?)""", entries, 500, (ps, e) -> {
                ps.setObject(1, e.week());
                ps.setString(2, e.category());
                ps.setInt(3, e.rank());
                ps.setString(4, e.showTitle());
                ps.setString(5, e.seasonTitle());
                ps.setObject(6, e.weeksInTop10());
            });
            contribution.incrementWriteCount(entries.size());
            log.info("넷플릭스 TOP 10 {}건 저장 (최근 {}주)", entries.size(), WEEKS);
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

    @Bean
    Step netflixTop10MatchStep() {
        return new StepBuilder("netflixTop10MatchStep", jobRepository).tasklet((contribution, ctx) -> {
            // 처음 보는 제목 + 지난번에 못 찾은 제목 (그사이 작품이 수집됐을 수 있다)
            List<String[]> unseen = jdbc.query("""
                    select distinct n.category, n.show_title from netflix_top10 n
                    left join netflix_title_map m using (category, show_title)
                    where m.show_title is null or m.tmdb_id is null""",
                    (rs, i) -> new String[] { rs.getString(1), rs.getString(2) });
            for (String[] u : unseen) {
                Integer tmdbId = searchTmdb(u[0], u[1]).orElse(null);
                jdbc.update("""
                        insert into netflix_title_map (category, show_title, tmdb_id) values (?, ?, ?)
                        on conflict (category, show_title) do update set tmdb_id = excluded.tmdb_id, searched_at = now()
                        """, u[0], u[1], tmdbId);
            }
            // 작품이 나중에 수집될 수도 있으니 연결은 매번 다시 한다
            int linked = jdbc.update("""
                    update netflix_title_map m set title_id = t.id
                    from title t where t.tmdb_id = m.tmdb_id
                      and t.type = case m.category when 'FILMS' then 'MOVIE' else 'TV' end
                      and m.title_id is distinct from t.id""");
            Integer missing = jdbc.queryForObject("""
                    select count(distinct (n.category, n.show_title)) from netflix_top10 n
                    join netflix_title_map m using (category, show_title) where m.title_id is null""", Integer.class);
            contribution.incrementWriteCount(unseen.size());
            log.info("넷플릭스 제목 검색 {}건, 연결 갱신 {}건, 연결 안 된 제목 {}건", unseen.size(), linked, missing);
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

    private Optional<Integer> searchTmdb(String category, String showTitle) {
        TitleType type = category.equals("FILMS") ? TitleType.MOVIE : TitleType.TV;
        List<DiscoverItem> results = tmdb.search(type, showTitle).results();
        if (results == null || results.isEmpty()) {
            log.info("TMDB 검색 결과 없음: [{}] {}", category, showTitle);
            return Optional.empty();
        }
        List<Integer> candidates = results.stream().map(DiscoverItem::id).toList();
        // 우리 DB에 있고 넷플릭스에서 볼 수 있는 작품만 인정 (검색 순서대로). 없으면 엉뚱한 작품과 잇지 않고 다음에 다시 찾는다.
        for (Integer id : candidates) {
            Boolean onNetflix = jdbc.queryForObject("""
                    select exists (select 1 from title t join title_provider tp on tp.title_id = t.id
                                   where t.tmdb_id = ? and t.type = ? and tp.provider_id = ?)""",
                    Boolean.class, id, type.name(), NETFLIX_PROVIDER_ID);
            if (Boolean.TRUE.equals(onNetflix)) {
                return Optional.of(id);
            }
        }
        log.info("넷플릭스에서 볼 수 있는 작품을 찾지 못함: [{}] {}", category, showTitle);
        return Optional.empty();
    }
}
