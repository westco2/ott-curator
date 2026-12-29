package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.review.ClaudeLlm;
import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.review.LlmRequest;
import dev.seomyeongin.ott.review.OllamaLlm;
import dev.seomyeongin.ott.review.ReviewVerdict;
import dev.seomyeongin.ott.review.ReviewVerdict.AmbiguityReason;
import dev.seomyeongin.ott.review.ReviewVerdict.Aspect;
import dev.seomyeongin.ott.review.ReviewVerdict.AspectOpinion;
import dev.seomyeongin.ott.review.ReviewVerdict.Sentiment;
import dev.seomyeongin.ott.review.TitleSummary;

/**
 * 리뷰 분석 잡과 한줄평 잡을 실제 Postgres에서 돌린다. LLM만 가짜로 바꾼다.
 * 재판정은 "키가 없으면 미뤘다가 나중에 처리"하는 흐름까지 보려고 Claude로 설정한다 (기본은 로컬 Qwen):
 * 리뷰에 "love"가 있으면 긍정, "hate"면 부정, "sarcasm"이면 확신도 낮은 긍정(재판정 대상).
 */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.llm.escalation=claude",
        "ott.llm.escalation-model=claude-haiku-5-5" })
@Import(TestcontainersConfiguration.class)
class ReviewJobsIntegrationTest {

    private static final Pattern REVIEW = Pattern.compile("\\[리뷰 (\\d+)][^\\n]*\\n(.*?)(?=\\n\\n\\[리뷰|$)", Pattern.DOTALL);

    @MockitoBean
    OllamaLlm local;
    @MockitoBean
    ClaudeLlm claude;

    @Autowired
    JobRunService jobs;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    JdbcTemplate jdbc;

    long movie;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, person cascade");
        movie = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, overview, tmdb_popularity, detail_fetched_at)
                values ('MOVIE', 1, '기생충', 'Parasite', '반지하 가족 이야기', 100, now()) returning id
                """, Long.class);
        jdbc.update("insert into title_quality (title_id, combined_pct, quality_score) values (?, 0.9, 0.9)", movie);
        review("r1", "I love this movie. The acting is superb and the story is great.");
        review("r2", "I love it, a masterpiece of tension and class satire, truly great.");
        review("r3", "I hate how the ending drags on, the second half lost me entirely.");
        review("r4", "Oh sure, two hours of my life well spent... sarcasm, obviously.");
        review("r5", "Good!");                                                            // 너무 짧음
        review("r6", "I love this movie. The acting is superb and the story is great.");  // r1과 중복

        given(local.generate(any())).willAnswer(inv -> answer(inv.getArgument(0), 0.95, 0.4));
        given(claude.available()).willReturn(false);
    }

    @Test
    void 전처리_분석_집계까지_돌고_Claude가_없으면_재판정을_미뤄둔다() throws Exception {
        JobExecution e = runAndWait(ReviewAnalyzeJobConfig.JOB_NAME, null);
        assertThat(e.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(jdbc.queryForMap("select string_agg(external_id || ':' || coalesce(excluded_reason, '-'), ',' order by external_id) x from review_raw"))
                .containsEntry("x", "r1:-,r2:-,r3:-,r4:-,r5:TOO_SHORT,r6:DUPLICATE");
        assertThat(jdbc.queryForObject("select count(distinct lang) from review_raw where lang = 'en'", Integer.class)).isOne();

        Map<String, Object> r4 = analysis("r4");
        assertThat(r4).containsEntry("escalation", "PENDING").containsEntry("model", "gemma4:26b");
        assertThat(analysis("r1")).containsEntry("sentiment", "POSITIVE").containsEntry("escalation", "NONE")
                .containsEntry("aspects", "{\"ACTING\": 1}");

        Map<String, Object> summary = jdbc.queryForMap("select * from title_review_summary where title_id = ?", movie);
        assertThat(summary).containsEntry("review_count", 4).containsEntry("positive_count", 3)
                .containsEntry("negative_count", 1).containsEntry("mixed_count", 0);
        assertThat(((Number) summary.get("positive_ratio")).doubleValue()).isEqualTo(0.75);
        double wilson = ((Number) summary.get("wilson")).doubleValue();
        assertThat(wilson).isBetween(0.25, 0.5);   // 4개 중 3개 긍정이어도 하한은 낮다
        assertThat(summary.get("aspects").toString()).contains("\"ACTING\": {\"neg\": 0, \"neu\": 0, \"pos\": 2}");

        Map<String, Object> quality = jdbc.queryForMap("select review_wilson, quality_score from title_quality where title_id = ?", movie);
        assertThat(((Number) quality.get("quality_score")).doubleValue())
                .isCloseTo(0.8 * 0.9 + 0.2 * wilson, org.assertj.core.data.Offset.offset(0.0002));

        // 다시 돌리면 이미 분석한 리뷰는 건너뛰고, 이제 Claude를 쓸 수 있으면 미뤄둔 리뷰만 재판정한다
        given(claude.available()).willReturn(true);
        given(claude.generate(any())).willAnswer(inv -> answer(inv.getArgument(0), 0.9, 0.9, Sentiment.NEGATIVE));
        JobExecution again = runAndWait(ReviewAnalyzeJobConfig.JOB_NAME, null);
        assertThat(again.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(writeCount(again, "reviewClassifyStep")).isZero();
        assertThat(analysis("r4")).containsEntry("escalation", "DONE").containsEntry("sentiment", "NEGATIVE")
                .containsEntry("local_sentiment", "POSITIVE").containsEntry("model", "claude-haiku-5-5");
        assertThat(jdbc.queryForObject("select negative_count from title_review_summary where title_id = ?", Integer.class, movie))
                .isEqualTo(2);
    }

    @Test
    void 의견_없는_글은_집계에서_빼고_재판정이_긍정을_혼합으로_깎으면_로컬_판정을_둔다() throws Exception {
        review("r7", "Synopsis: a poor family schemes to become employed by a wealthy household. Read more at example.com");
        given(claude.available()).willReturn(true);
        given(claude.generate(any())).willAnswer(inv -> answer(inv.getArgument(0), 0.9, 0.9, Sentiment.MIXED));

        JobExecution e = runAndWait(ReviewAnalyzeJobConfig.JOB_NAME, null);
        assertThat(e.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(analysis("r7")).containsEntry("sentiment", "NONE").containsEntry("escalation", "NONE");
        // r4: 로컬 긍정(확신 낮음) → 재판정 혼합 → 로컬 판정 유지, 재판정은 끝난 것으로
        assertThat(analysis("r4")).containsEntry("sentiment", "POSITIVE").containsEntry("escalation", "DONE")
                .containsEntry("local_sentiment", "POSITIVE").containsEntry("model", "gemma4:26b")
                .containsEntry("aspects", "{}");
        Map<String, Object> summary = jdbc.queryForMap("select * from title_review_summary where title_id = ?", movie);
        assertThat(summary).containsEntry("review_count", 4).containsEntry("positive_count", 3)
                .containsEntry("negative_count", 1).containsEntry("mixed_count", 0);
        assertThat(summary.get("languages").toString()).isEqualTo("{\"en\": 4}");
    }

    @Test
    void 재판정_묶음이_실패하면_하나씩_다시_물어_실패한_리뷰만_미뤄둔다() throws Exception {
        review("r7", "What a delightful way to waste an evening, sarcasm fully intended here.");
        given(claude.available()).willReturn(true);
        given(claude.generate(any())).willAnswer(inv -> {
            LlmRequest<?> req = inv.getArgument(0);
            if (req.user().contains("well spent")) {   // r4가 들어 있으면 실패
                throw new LlmException("응답 형식이 맞지 않음");
            }
            return answer(req, 0.9, 0.9, Sentiment.NEGATIVE);
        });

        assertThat(runAndWait(ReviewAnalyzeJobConfig.JOB_NAME, null).getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(analysis("r4")).containsEntry("escalation", "PENDING").containsEntry("sentiment", "POSITIVE");
        assertThat(analysis("r7")).containsEntry("escalation", "DONE").containsEntry("sentiment", "NEGATIVE");
    }

    @Test
    void 한줄평은_한_번만_만들고_입력이_같으면_다시_만들지_않는다() throws Exception {
        runAndWait(ReviewAnalyzeJobConfig.JOB_NAME, null);

        JobExecution e = runAndWait(TitleSummaryJobConfig.JOB_NAME, 5L);
        assertThat(e.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        Map<String, Object> s = jdbc.queryForMap("select * from title_review_summary where title_id = ?", movie);
        assertThat(s).containsEntry("one_liner", "가난과 계급을 꿰뚫는 블랙코미디")
                .containsEntry("insufficient_reviews", true)   // 리뷰 4개 < 10개
                .containsEntry("summary_model", "gemma4:26b")  // Claude 키가 없으면 로컬 모델
                .containsEntry("summary_review_count", 4);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<LlmRequest<?>> captor = org.mockito.ArgumentCaptor.forClass(LlmRequest.class);
        verify(local, org.mockito.Mockito.atLeastOnce()).generate(captor.capture());
        String prompt = captor.getAllValues().stream().filter(r -> r.type() == TitleSummary.class).findFirst()
                .orElseThrow().user();
        assertThat(prompt).contains("작품: 기생충 (Parasite)", "줄거리: 반지하 가족 이야기", "긍정 3 · 부정 1",
                "연기 호평 2", "[긍정] 연기가 좋음", "리뷰 부족");
        assertThat(prompt.split("연기가 좋음", -1)).hasSize(2);   // 같은 의견은 한 번만

        runAndWait(TitleSummaryJobConfig.JOB_NAME, 5L);
        verify(local, times(1)).generate(ArgumentMatchers.<LlmRequest<TitleSummary>>argThat(r -> r.type() == TitleSummary.class));
    }

    // ---- 가짜 LLM

    private Object answer(LlmRequest<?> req, double confident, double unsure) {
        return answer(req, confident, unsure, null);
    }

    private Object answer(LlmRequest<?> req, double confident, double unsure, Sentiment forced) {
        if (req.type() == TitleSummary.class) {
            return new TitleSummary("가난과 계급을 꿰뚫는 블랙코미디", List.of("연기", "각본", "연출"), List.of("후반 전개", "잔혹함"),
                    "사회 풍자를 좋아하는 분", "가벼운 영화를 찾는 분", "호평이 많지만 결말은 갈림");
        }
        List<ReviewVerdict> results = new ArrayList<>();
        Matcher m = REVIEW.matcher(req.user());
        while (m.find()) {
            String text = m.group(2);
            Sentiment s = forced != null ? forced : text.startsWith("Synopsis") ? Sentiment.NONE
                    : text.contains("hate") ? Sentiment.NEGATIVE : Sentiment.POSITIVE;
            double confidence = text.contains("sarcasm") ? unsure : confident;
            List<AspectOpinion> aspects = text.contains("acting") || text.contains("love")
                    ? List.of(new AspectOpinion(Aspect.ACTING, 1)) : List.of();
            if (s == Sentiment.NONE) {
                results.add(new ReviewVerdict(Integer.parseInt(m.group(1)), s, 0, confidence, AmbiguityReason.NONE,
                        List.of(), List.of(), false));
                continue;
            }
            results.add(new ReviewVerdict(Integer.parseInt(m.group(1)), s, s == Sentiment.POSITIVE ? 0.8 : -0.7,
                    confidence, AmbiguityReason.NONE, aspects, List.of(s == Sentiment.POSITIVE ? "연기가 좋음" : "결말이 늘어짐"),
                    false));
        }
        return new ReviewVerdict.Batch(results);
    }

    // ---- helpers

    private void review(String externalId, String content) {
        jdbc.update("""
                insert into review_raw (title_id, source, external_id, author, content, content_hash, source_created_at)
                values (?, 'TMDB', ?, 'a', ?, encode(sha256(convert_to(?, 'UTF8')), 'hex'), now())
                """, movie, externalId, content, content);
    }

    private Map<String, Object> analysis(String externalId) {
        Map<String, Object> row = jdbc.queryForMap("""
                select a.sentiment, a.escalation, a.model, a.local_sentiment, a.aspects::text as aspects
                from review_analysis a join review_raw r on r.id = a.review_id where r.external_id = ?
                """, externalId);
        return row;
    }

    private long writeCount(JobExecution e, String step) {
        return e.getStepExecutions().stream().filter(s -> s.getStepName().equals(step)).findFirst().orElseThrow()
                .getWriteCount();
    }

    private JobExecution runAndWait(String jobName, Long limit) throws Exception {
        long id = jobs.start(jobName, limit).getId();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        JobExecution e;
        do {
            Thread.sleep(100);
            e = jobRepository.getJobExecution(id);
        } while (e.isRunning() && System.nanoTime() < deadline);
        return e;
    }
}
