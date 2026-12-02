package dev.seomyeongin.ott.batch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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
import dev.seomyeongin.ott.review.SummaryGenerator;
import dev.seomyeongin.ott.review.SummaryPromptBuilder;
import dev.seomyeongin.ott.review.TitleSummary;

/**
 * 작품별 AI 한줄평 잡 (설계 5-4). 한 번 만들면 캐시하고, 리뷰가 20% 이상 늘었거나 입력이 바뀐 작품만 다시 만든다.
 * 리뷰가 있는 인기작부터 처리하며, 한 번에 ott.review.summary-max-per-run(또는 잡 파라미터 limit)개까지만 만든다.
 */
@Configuration
public class TitleSummaryJobConfig {

    public static final String JOB_NAME = "titleSummaryJob";
    private static final Logger log = LoggerFactory.getLogger(TitleSummaryJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final SummaryGenerator generator;
    private final SummaryPromptBuilder prompts;
    private final OttProperties.Review props;

    public TitleSummaryJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            SummaryGenerator generator, SummaryPromptBuilder prompts, OttProperties props) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.generator = generator;
        this.prompts = prompts;
        this.props = props.review();
    }

    record Generated(long titleId, SummaryPromptBuilder.Prompt prompt, String inputHash, TitleSummary summary,
            String model) {
    }

    @Bean
    Job titleSummaryJob(Step titleSummaryStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(titleSummaryStep).build();
    }

    @Bean
    Step titleSummaryStep(ListItemReader<Long> titlesToSummarizeReader) {
        return new StepBuilder("titleSummaryStep", jobRepository)
                .<Long, Generated>chunk(5)
                .transactionManager(txManager)
                .reader(titlesToSummarizeReader)
                .processor(this::generate)
                .writer(chunk -> chunk.getItems().forEach(this::save))
                .faultTolerant()
                .skip(LlmException.class)
                .skipLimit(20)
                .build();
    }

    /** 입력이 지난번과 같으면 null을 돌려 건너뛴다 (filterCount) */
    private Generated generate(Long titleId) {
        SummaryPromptBuilder.Prompt prompt = prompts.build(titleId, props.summaryMinReviews());
        String hash = sha256(generator.currentModel() + "\n" + prompt.text());
        String previous = jdbc.query("select summary_input_hash from title_review_summary where title_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, titleId);
        if (hash.equals(previous)) {
            return null;
        }
        SummaryGenerator.Generated g = generator.generate(prompt.text());
        return new Generated(titleId, prompt, hash, g.summary(), g.model());
    }

    private void save(Generated g) {
        TitleSummary s = g.summary();
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    insert into title_review_summary (title_id, review_count, positive_count, negative_count, mixed_count,
                        one_liner, pros, cons, recommend_for, not_for, consensus, insufficient_reviews,
                        summary_model, summary_input_hash, summary_review_count, summary_generated_at)
                    values (?, 0, 0, 0, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                    on conflict (title_id) do update set
                        one_liner = excluded.one_liner, pros = excluded.pros, cons = excluded.cons,
                        recommend_for = excluded.recommend_for, not_for = excluded.not_for,
                        consensus = excluded.consensus, insufficient_reviews = excluded.insufficient_reviews,
                        summary_model = excluded.summary_model, summary_input_hash = excluded.summary_input_hash,
                        summary_review_count = excluded.summary_review_count, summary_generated_at = now()
                    """);
            ps.setLong(1, g.titleId());
            ps.setString(2, s.oneLiner().strip());
            ps.setArray(3, con.createArrayOf("text", trimmed(s.pros(), 3)));
            ps.setArray(4, con.createArrayOf("text", trimmed(s.cons(), 2)));
            ps.setString(5, s.recommendFor());
            ps.setString(6, s.notFor());
            ps.setString(7, s.consensus());
            ps.setBoolean(8, g.prompt().insufficient());
            ps.setString(9, g.model());
            ps.setString(10, g.inputHash());
            ps.setInt(11, g.prompt().reviewCount());
            return ps;
        });
    }

    /**
     * 대상: 한줄평이 없거나, 만든 뒤 리뷰가 20% 이상 늘어난 작품 (리뷰가 0개였다가 생긴 경우 포함).
     * 리뷰 있는 작품 → 인기순.
     */
    @Bean
    @StepScope
    ListItemReader<Long> titlesToSummarizeReader(@Value("#{jobParameters['limit']}") Long limit) {
        long max = limit != null ? limit : props.summaryMaxPerRun();
        List<Long> ids = jdbc.queryForList("""
                select t.id
                from title t
                left join title_review_summary s on s.title_id = t.id
                where t.detail_fetched_at is not null
                  and (s.summary_generated_at is null
                       or s.review_count >= greatest(1, ceil(coalesce(s.summary_review_count, 0) * 1.2)))
                order by coalesce(s.review_count, 0) > 0 desc, t.tmdb_popularity desc nulls last, t.id
                limit ?
                """, Long.class, max);
        log.info("한줄평 대상 {}편 (모델 {})", ids.size(), generator.currentModel());
        return new ListItemReader<>(ids);
    }

    private static String[] trimmed(List<String> values, int max) {
        return values == null ? new String[0]
                : values.stream().filter(v -> v != null && !v.isBlank()).map(String::strip).limit(max)
                        .toArray(String[]::new);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
