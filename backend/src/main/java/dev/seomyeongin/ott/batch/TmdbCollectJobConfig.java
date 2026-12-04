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

    /** 오늘 목록과 저장된 OTT 정보가 달라 그날 상세를 다시 받는 작품 수 상한 (목록이 이상하게 와도 폭주하지 않게) */
    static final int MAX_CHANGED_PER_RUN = 3000;

    @Bean
    @StepScope
    ListItemReader<TitleRef> titlesToFetchReader() {
        Instant staleBefore = Instant.now().minus(props.tmdb().detailRefreshDays(), ChronoUnit.DAYS);
        List<Long> changed = providerChanged();
        List<TitleRef> refs = jdbc.query("""
                select id, type, tmdb_id from title
                where detail_fetched_at is null or detail_fetched_at < ? or id = any(?)
                order by detail_fetched_at is null desc, id = any(?) desc, detail_fetched_at, tmdb_popularity desc nulls last
                """, (rs, i) -> new TitleRef(rs.getLong(1), TitleType.valueOf(rs.getString(2)), rs.getInt(3)),
                java.sql.Timestamp.from(staleBefore), changed.toArray(Long[]::new), changed.toArray(Long[]::new));
        log.info("상세 수집 대상 {}건 (그중 OTT가 바뀐 것 같은 작품 {}건)", refs.size(), changed.size());
        return new ListItemReader<>(refs);
    }

    /**
     * 오늘 받은 OTT 목록과 저장된 OTT 정보가 다른 작품 (상세를 7일마다 다시 받기 전에 OTT 추가 · 종료를 반영하려고).
     * <ul>
     *   <li>들어옴: 이번 목록에 있는데 저장된 그 OTT 정보가 없다</li>
     *   <li>내려감: 저장된 그 OTT 정보(목록과 같은 이용 방식: 구독 등)가 있는데, 끝까지 받은 이번 목록에 없다</li>
     * </ul>
     * 실제로 바뀌었는지는 상세(작품별 OTT 정보)를 다시 받아 확인한다. 오늘 이미 상세를 받은 작품은 빼서 매일 반복되지 않게 한다.
     * DB 안의 비교라 몇십 ms면 끝난다.
     */
    List<Long> providerChanged() {
        String[] monetizations = java.util.Arrays.stream(props.tmdb().monetizationTypes().split("[|,]"))
                .map(s -> s.strip().toUpperCase()).filter(s -> !s.isEmpty()).toArray(String[]::new);
        return jdbc.queryForList("""
                with runs as (select provider_id, type, started_at, complete from discover_run
                              where finished_at is not null and finished_at > now() - interval '20 hours'),
                added as (
                    select s.title_id from discover_seen s join title t on t.id = s.title_id
                    join runs r on r.provider_id = s.provider_id and r.type = t.type and s.seen_at >= r.started_at
                    where not exists (select 1 from title_provider tp where tp.title_id = s.title_id and tp.provider_id = s.provider_id)),
                removed as (
                    select tp.title_id from title_provider tp join title t on t.id = tp.title_id
                    join runs r on r.provider_id = tp.provider_id and r.type = t.type and r.complete
                    where tp.monetization = any(?)
                      and not exists (select 1 from discover_seen s where s.title_id = tp.title_id
                                      and s.provider_id = tp.provider_id and s.seen_at >= r.started_at))
                select id from title
                where id in (select title_id from added union select title_id from removed)
                  and detail_fetched_at is not null and detail_fetched_at < now() - interval '20 hours'
                order by tmdb_popularity desc nulls last
                limit ?
                """, Long.class, monetizations, MAX_CHANGED_PER_RUN);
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
