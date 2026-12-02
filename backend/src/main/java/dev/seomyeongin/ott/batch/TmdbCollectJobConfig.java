package dev.seomyeongin.ott.batch;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TitleDetail;
import dev.seomyeongin.ott.source.tmdb.TmdbApiException;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import dev.seomyeongin.ott.source.tmdb.TmdbDetailMapper;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.ProviderItem;
import tools.jackson.databind.JsonNode;

/**
 * TMDB 수집 잡: OTT 목록 동기화 → OTT별 작품 목록(discover) → 작품 상세(청크, 병렬 처리).
 * 상세 단계는 "아직 상세가 없거나 오래된 작품"만 읽으므로, 실패 후 다시 실행해도 남은 것부터 이어서 처리된다.
 */
@Configuration
public class TmdbCollectJobConfig {

    public static final String JOB_NAME = "tmdbCollectJob";
    private static final Logger log = LoggerFactory.getLogger(TmdbCollectJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final TmdbClient tmdb;
    private final JdbcTemplate jdbc;
    private final OttProperties props;

    public TmdbCollectJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, TmdbClient tmdb,
            JdbcTemplate jdbc, OttProperties props) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.tmdb = tmdb;
        this.jdbc = jdbc;
        this.props = props;
    }

    @Bean
    Job tmdbCollectJob(Step tmdbProviderSyncStep, Step tmdbDiscoverStep, Step tmdbDetailStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(tmdbProviderSyncStep)
                .next(tmdbDiscoverStep)
                .next(tmdbDetailStep)
                .build();
    }

    /** 1) 지역의 OTT 목록을 저장하고, 설정의 provider-names와 맞는 것만 수집 대상으로 켠다. */
    @Bean
    Step tmdbProviderSyncStep() {
        return new StepBuilder("tmdbProviderSyncStep", jobRepository).tasklet((contribution, ctx) -> {
            requireApiKey();
            ProviderNameMatcher matcher = new ProviderNameMatcher(props.tmdb().providerNames());
            List<ProviderItem> all = new ArrayList<>(tmdb.watchProviders(TitleType.MOVIE).results());
            all.addAll(tmdb.watchProviders(TitleType.TV).results());
            String region = tmdb.region();
            for (ProviderItem p : all) {
                jdbc.update("""
                        insert into provider (id, name, logo_path, display_priority, enabled) values (?, ?, ?, ?, ?)
                        on conflict (id) do update set name = excluded.name, logo_path = excluded.logo_path,
                            display_priority = excluded.display_priority, enabled = excluded.enabled, updated_at = now()
                        """, p.providerId(), p.providerName(), p.logoPath(),
                        p.displayPriorities() == null ? null : p.displayPriorities().get(region),
                        matcher.matches(p.providerName()));
            }
            List<String> enabled = jdbc.queryForList("select name from provider where enabled order by display_priority",
                    String.class);
            log.info("{} OTT {}개 중 수집 대상 {}개: {}", region, all.size(), enabled.size(), enabled);
            contribution.incrementWriteCount(all.size());
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

    /** 2) 수집 대상 OTT × (영화, 드라마)마다 작품 목록을 받아 작품을 등록한다. 페이지마다 커밋, 재시작 시 이어서. */
    @Bean
    Step tmdbDiscoverStep() {
        return new StepBuilder("tmdbDiscoverStep", jobRepository)
                .tasklet(new TmdbDiscoverTasklet(tmdb, jdbc, props), txManager)
                .build();
    }

    /** 3) 상세가 없거나 오래된 작품의 상세 · 외부 ID · 키워드 · 출연진 · OTT · 리뷰를 가져온다. */
    @Bean
    Step tmdbDetailStep(ListItemReader<TitleRef> titlesToFetchReader, TitleDetailWriter writer) {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("tmdb-detail-");
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(8);   // 응답 대기 동안 다른 요청을 보내되, 전체 속도는 RateLimiter가 제한
        return new StepBuilder("tmdbDetailStep", jobRepository)
                .<TitleRef, TitleDetail>chunk(20)
                .transactionManager(txManager)
                .reader(titlesToFetchReader)
                .processor(detailProcessor())
                .writer(writer)
                .taskExecutor(executor)
                .faultTolerant()
                .skip(TmdbApiException.class)   // 한 작품의 실패가 잡 전체를 멈추지 않게
                .skipLimit(200)
                .build();
    }

    @Bean
    @StepScope
    ListItemReader<TitleRef> titlesToFetchReader() {
        Instant staleBefore = Instant.now().minus(props.tmdb().detailRefreshDays(), ChronoUnit.DAYS);
        List<TitleRef> refs = jdbc.query("""
                select id, type, tmdb_id from title
                where detail_fetched_at is null or detail_fetched_at < ?
                order by detail_fetched_at nulls first, tmdb_popularity desc nulls last
                """, (rs, i) -> new TitleRef(rs.getLong(1), TitleType.valueOf(rs.getString(2)), rs.getInt(3)),
                java.sql.Timestamp.from(staleBefore));
        log.info("상세 수집 대상 {}건", refs.size());
        return new ListItemReader<>(refs);
    }

    private ItemProcessor<TitleRef, TitleDetail> detailProcessor() {
        return ref -> {
            try {
                JsonNode detail = tmdb.detail(ref.type(), ref.tmdbId());
                JsonNode reviews = tmdb.reviews(ref.type(), ref.tmdbId());
                return TmdbDetailMapper.map(ref.id(), ref.type(), detail, reviews, tmdb.region());
            } catch (TmdbApiException e) {
                if (e.isNotFound()) {
                    return TitleDetail.notFound(ref.id(), ref.type(), ref.tmdbId());
                }
                throw e;
            }
        };
    }

    private void requireApiKey() {
        if (!props.tmdb().hasApiKey()) {
            throw new IllegalStateException("TMDB_API_KEY가 설정되지 않았습니다.");
        }
    }
}
