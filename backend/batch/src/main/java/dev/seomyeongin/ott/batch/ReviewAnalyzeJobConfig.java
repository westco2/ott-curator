package dev.seomyeongin.ott.batch;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.review.ReviewAnalyzer;
import dev.seomyeongin.ott.review.ReviewAnalyzer.ReviewInput;
import dev.seomyeongin.ott.review.ReviewPrompts;
import dev.seomyeongin.ott.review.ReviewVerdict;

/**
 * 리뷰 분석 잡 (설계 5-1 ~ 5-3).
 * <ol>
 *   <li>전처리: 언어 감지, 너무 짧은 리뷰 · 중복 · 작품당 한도 초과 제외</li>
 *   <li>분석: 바뀌었거나 아직 분석 안 한 리뷰만 로컬 모델로 (인기작부터). 확신도 낮으면 재판정 모델(기본 Qwen)이 다시</li>
 *   <li>재판정: 전에 재판정 모델을 못 써서 PENDING으로 남은 리뷰 (Claude로 설정했는데 키가 없던 경우 등)</li>
 *   <li>집계: 작품별 긍정 비율 · Wilson 하한 · 측면별 호불호 → 품질점수에 반영</li>
 * </ol>
 * 잡 파라미터 limit으로 분석할 리뷰 수를 제한할 수 있다 (로컬 모델로 리뷰당 약 3초).
 */
@Configuration
public class ReviewAnalyzeJobConfig {

    public static final String JOB_NAME = "reviewAnalyzeJob";
    private static final Logger log = LoggerFactory.getLogger(ReviewAnalyzeJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final ReviewAnalyzer analyzer;
    private final OttProperties.Review props;

    public ReviewAnalyzeJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            ReviewAnalyzer analyzer, OttProperties props) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.analyzer = analyzer;
        this.props = props.review();
    }

    @Bean
    Job reviewAnalyzeJob(Step reviewPreprocessStep, Step reviewClassifyStep, Step reviewEscalateStep,
            Step reviewAggregateStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(reviewPreprocessStep)
                .next(reviewClassifyStep)
                .next(reviewEscalateStep)
                .next(reviewAggregateStep)
                .build();
    }

    // ---- 1. 전처리

    @Bean
    Step reviewPreprocessStep() {
        return SqlStep.of("reviewPreprocessStep", """
                update review_raw set lang = case
                    when length(regexp_replace(content, '[^가-힣]', '', 'g')) * 5 > length(content) then 'ko'
                    when content ~ '[ぁ-んァ-ヶ]' then 'ja'
                    when length(regexp_replace(content, '[^A-Za-z]', '', 'g')) * 2 > length(content) then 'en'
                    else 'other' end;

                update review_raw set excluded_reason = null where excluded_reason is not null;

                update review_raw set excluded_reason = 'TOO_SHORT' where length(btrim(content)) < %1$d;

                update review_raw r set excluded_reason = 'DUPLICATE'
                from (select id, row_number() over (partition by title_id, content_hash order by id) rn
                      from review_raw where excluded_reason is null) d
                where d.id = r.id and d.rn > 1;

                update review_raw r set excluded_reason = 'OVER_LIMIT'
                from (select id, row_number() over (partition by title_id
                                                    order by source_created_at desc nulls last, id desc) rn
                      from review_raw where excluded_reason is null) d
                where d.id = r.id and d.rn > %2$d;

                delete from review_analysis a using review_raw r
                where r.id = a.review_id and r.excluded_reason is not null;
                """.formatted(props.minLength(), props.maxPerTitle()), jobRepository, txManager, jdbc);
    }

    // ---- 2. 분석

    @Bean
    Step reviewClassifyStep(ListItemReader<ReviewAnalysisWriter.Item> reviewsToAnalyzeReader) {
        return new StepBuilder("reviewClassifyStep", jobRepository)
                .<ReviewAnalysisWriter.Item, ReviewAnalysisWriter.Item>chunk(props.batchSize())
                .transactionManager(txManager)
                .reader(reviewsToAnalyzeReader)
                .writer(new ReviewAnalysisWriter(analyzer, jdbc))
                // 묶음이 실패하면 리뷰를 하나씩 다시 보내 보고, 그래도 실패하는 리뷰만 건너뛴다
                .faultTolerant()
                .skip(LlmException.class)
                .skipLimit(200)
                .build();
    }

    /** 아직 분석 안 했거나, 리뷰가 수정됐거나, 프롬프트가 바뀐 리뷰. 인기작부터 처리한다. */
    @Bean
    @StepScope
    ListItemReader<ReviewAnalysisWriter.Item> reviewsToAnalyzeReader(
            @Value("#{jobParameters['limit']}") Long limit) {
        List<ReviewAnalysisWriter.Item> items = jdbc.query("""
                select r.id, r.content_hash, r.content, t.title_ko, t.original_title, t.type
                from review_raw r
                join title t on t.id = r.title_id
                left join review_analysis a on a.review_id = r.id
                where r.excluded_reason is null
                  and (a.review_id is null or a.content_hash <> r.content_hash or a.prompt_version <> ?)
                order by t.tmdb_popularity desc nulls last, r.title_id, r.id
                limit ?
                """, (rs, i) -> new ReviewAnalysisWriter.Item(rs.getLong("id"), rs.getString("content_hash"),
                        new ReviewInput(rs.getLong("id"),
                                rs.getString("title_ko") != null ? rs.getString("title_ko") : rs.getString("original_title"),
                                "MOVIE".equals(rs.getString("type")) ? "영화" : "드라마",
                                rs.getString("content"))),
                ReviewPrompts.REVIEW_PROMPT_VERSION, limit == null ? Integer.MAX_VALUE : limit);
        log.info("분석할 리뷰 {}개 (모델 {})", items.size(), analyzer.localModel());
        return new ListItemReader<>(items);
    }

    // ---- 3. 재판정: 분류 단계가 PENDING으로 남긴 리뷰를 재판정 모델이 한꺼번에 처리 (모델을 한 번만 올린다)

    @Bean
    Step reviewEscalateStep(ListItemReader<ReviewAnalysisWriter.Item> pendingEscalationReader) {
        ReviewAnalysisWriter helper = new ReviewAnalysisWriter(analyzer, jdbc);
        return new StepBuilder("reviewEscalateStep", jobRepository)
                .<ReviewAnalysisWriter.Item, ReviewAnalysisWriter.Item>chunk(props.batchSize())
                .transactionManager(txManager)
                .reader(pendingEscalationReader)
                .writer(chunk -> {
                    List<ReviewAnalysisWriter.Item> items = List.copyOf(chunk.getItems());
                    List<ReviewAnalysisWriter.Row> rows = helper.rejudged(items,
                            items.stream().map(item -> localVerdict(item.reviewId())).toList()).stream()
                            .filter(row -> row.escalation().equals("DONE"))
                            .toList();
                    helper.save(rows);
                })
                .build();
    }

    @Bean
    @StepScope
    ListItemReader<ReviewAnalysisWriter.Item> pendingEscalationReader() {
        java.util.Optional<String> problem = analyzer.escalationProblem();
        if (problem.isPresent()) {
            int pending = jdbc.queryForObject("select count(*) from review_analysis where escalation = 'PENDING'",
                    Integer.class);
            log.warn("재판정 대기 {}개를 건너뜀: {}", pending, problem.get());
            return new ListItemReader<>(List.of());
        }
        return new ListItemReader<>(jdbc.query("""
                select r.id, r.content_hash, r.content, t.title_ko, t.original_title, t.type
                from review_analysis a
                join review_raw r on r.id = a.review_id
                join title t on t.id = r.title_id
                where a.escalation = 'PENDING' and a.content_hash = r.content_hash
                order by t.tmdb_popularity desc nulls last, r.id
                """, (rs, i) -> new ReviewAnalysisWriter.Item(rs.getLong("id"), rs.getString("content_hash"),
                        new ReviewInput(rs.getLong("id"),
                                rs.getString("title_ko") != null ? rs.getString("title_ko") : rs.getString("original_title"),
                                "MOVIE".equals(rs.getString("type")) ? "영화" : "드라마",
                                rs.getString("content")))));
    }

    /** 불일치 기록용으로 저장된 로컬 판정만 꺼낸다 */
    private ReviewVerdict localVerdict(long reviewId) {
        String sentiment = jdbc.queryForObject("select sentiment from review_analysis where review_id = ?",
                String.class, reviewId);
        return new ReviewVerdict(1, ReviewVerdict.Sentiment.valueOf(sentiment), 0, 0,
                ReviewVerdict.AmbiguityReason.NONE, List.of(), List.of(), false);
    }

    // ---- 4. 집계

    /**
     * 의견 없음(NONE: 줄거리 소개 · 홍보 등)은 리뷰 수 · 비율 · 측면 · 언어 어디에도 넣지 않는다.
     * 긍정 비율 = (긍정 + 혼합/2) / 전체. Wilson 하한(95%)은 리뷰가 적을수록 낮게 잡혀 과대평가를 막는다.
     * 리뷰 3개 이상인 작품만 품질점수에 20% 반영한다 (qualityStep과 같은 식).
     */
    @Bean
    Step reviewAggregateStep() {
        return SqlStep.of("reviewAggregateStep", """
                insert into title_review_summary (title_id, review_count, positive_count, negative_count, mixed_count,
                                                  positive_ratio, wilson, aspects, languages, stats_updated_at)
                with counted as (
                    select r.title_id, count(*) as n,
                           count(*) filter (where a.sentiment = 'POSITIVE') as pos,
                           count(*) filter (where a.sentiment = 'NEGATIVE') as neg,
                           count(*) filter (where a.sentiment = 'MIXED') as mix
                    from review_analysis a join review_raw r on r.id = a.review_id
                    where r.excluded_reason is null and a.sentiment <> 'NONE'
                    group by r.title_id
                ),
                ratio as (
                    select *, (pos + 0.5 * mix) / n as p from counted
                ),
                aspect_counts as (
                    select r.title_id, e.key,
                           count(*) filter (where e.value::int > 0) as pos,
                           count(*) filter (where e.value::int < 0) as neg,
                           count(*) filter (where e.value::int = 0) as neu
                    from review_analysis a join review_raw r on r.id = a.review_id
                    cross join jsonb_each(a.aspects) e
                    where r.excluded_reason is null and a.sentiment <> 'NONE'
                    group by r.title_id, e.key
                ),
                aspects as (
                    select title_id, jsonb_object_agg(key, jsonb_build_object('pos', pos, 'neg', neg, 'neu', neu)) as j
                    from aspect_counts group by title_id
                ),
                langs as (
                    select title_id, jsonb_object_agg(lang, c) as j
                    from (select r.title_id, coalesce(r.lang, 'other') as lang, count(*) as c
                          from review_analysis a join review_raw r on r.id = a.review_id
                          where r.excluded_reason is null and a.sentiment <> 'NONE' group by 1, 2) x
                    group by title_id
                )
                select r.title_id, r.n, r.pos, r.neg, r.mix, round(r.p, 4),
                       round(((r.p + 1.9208 / r.n - 1.96 * sqrt((r.p * (1 - r.p) + 0.9604 / r.n) / r.n))
                              / (1 + 3.8416 / r.n))::numeric, 4),
                       coalesce(a.j, '{}'), coalesce(l.j, '{}'), now()
                from ratio r
                left join aspects a on a.title_id = r.title_id
                left join langs l on l.title_id = r.title_id
                on conflict (title_id) do update set
                    review_count = excluded.review_count, positive_count = excluded.positive_count,
                    negative_count = excluded.negative_count, mixed_count = excluded.mixed_count,
                    positive_ratio = excluded.positive_ratio, wilson = excluded.wilson,
                    aspects = excluded.aspects, languages = excluded.languages, stats_updated_at = now();

                update title_review_summary s
                set review_count = 0, positive_count = 0, negative_count = 0, mixed_count = 0,
                    positive_ratio = null, wilson = null, aspects = '{}', languages = '{}', stats_updated_at = now()
                where s.review_count > 0 and not exists (
                    select 1 from review_analysis a join review_raw r on r.id = a.review_id
                    where r.title_id = s.title_id and r.excluded_reason is null and a.sentiment <> 'NONE');

                update title_quality q
                set review_wilson = case when s.review_count >= 3 then s.wilson end
                from title_review_summary s
                where s.title_id = q.title_id
                  and q.review_wilson is distinct from case when s.review_count >= 3 then s.wilson end;

                update title_quality
                set quality_score = case when review_wilson is null then combined_pct
                                         else 0.8 * combined_pct + 0.2 * review_wilson end
                where quality_score is distinct from case when review_wilson is null then combined_pct
                                                          else 0.8 * combined_pct + 0.2 * review_wilson end;
                """, jobRepository, txManager, jdbc);
    }
}
