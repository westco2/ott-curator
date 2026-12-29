package dev.seomyeongin.ott.batch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.review.ReviewAnalyzer;
import dev.seomyeongin.ott.review.ReviewAnalyzer.ReviewInput;
import dev.seomyeongin.ott.review.ReviewPrompts;
import dev.seomyeongin.ott.review.ReviewVerdict;
import tools.jackson.databind.json.JsonMapper;

/**
 * 청크(= 한 프롬프트에 묶을 리뷰 수)를 로컬 모델로 분류해 저장한다. 확신도가 낮은 리뷰는 로컬 결과와 함께 PENDING으로
 * 표시만 해 두고, 분류가 모두 끝난 뒤 재판정 단계(reviewEscalateStep)가 한꺼번에 처리한다.
 * 분류 중에 재판정 모델을 번갈아 부르면 로컬 모델 두 개가 메모리에 번갈아 올라가 느려지기 때문이다.
 * {@link #rejudged}는 재판정 단계가 쓴다.
 */
public class ReviewAnalysisWriter implements ItemWriter<ReviewAnalysisWriter.Item> {

    public record Item(long reviewId, String contentHash, ReviewInput input) {
    }

    private static final Logger log = LoggerFactory.getLogger(ReviewAnalysisWriter.class);

    private final ReviewAnalyzer analyzer;
    private final JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public ReviewAnalysisWriter(ReviewAnalyzer analyzer, JdbcTemplate jdbc) {
        this.analyzer = analyzer;
        this.jdbc = jdbc;
    }

    @Override
    public void write(Chunk<? extends Item> chunk) {
        List<? extends Item> items = chunk.getItems();
        List<ReviewVerdict> verdicts = analyzer.classify(items.stream().map(Item::input).toList());
        List<Row> rows = new ArrayList<>(items.size());
        List<Item> unsureItems = new ArrayList<>();
        List<ReviewVerdict> unsureVerdicts = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (analyzer.needsEscalation(verdicts.get(i))) {
                unsureItems.add(items.get(i));
                unsureVerdicts.add(verdicts.get(i));
            } else {
                rows.add(new Row(items.get(i), verdicts.get(i), analyzer.localModel(), "NONE", null));
            }
        }
        rows.addAll(pending(unsureItems, unsureVerdicts));
        save(rows);
    }

    /**
     * 재판정 (묶어서 한 번에). 묶음이 실패하면 하나씩 다시 물어 문제 있는 글 하나가 나머지까지 막지 않게 하고,
     * 그래도 실패한 것만 PENDING으로 남겨 다음 실행에서 다시 시도한다 (남은 수는 새벽 알림에 나온다).
     */
    List<Row> rejudged(List<Item> items, List<ReviewVerdict> locals) {
        List<ReviewVerdict> remote;
        try {
            remote = analyzer.rejudge(items.stream().map(Item::input).toList());
        } catch (LlmException e) {
            if (items.size() == 1) {
                log.warn("재판정 실패 (리뷰 {}): {}", items.getFirst().reviewId(), e.getMessage());
                return pending(items, locals);
            }
            log.warn("재판정 묶음 {}개 실패, 하나씩 다시: {}", items.size(), e.getMessage());
            List<Row> rows = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                rows.addAll(rejudged(List.of(items.get(i)), List.of(locals.get(i))));
            }
            return rows;
        }
        List<Row> rows = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            String local = locals.get(i).sentiment().name();
            rows.add(ReviewAnalyzer.keepLocal(locals.get(i).sentiment(), remote.get(i).sentiment())
                    ? new Row(items.get(i), null, analyzer.localModel(), "DONE", local)
                    : new Row(items.get(i), remote.get(i), analyzer.escalationModel(), "DONE", local));
        }
        return rows;
    }

    private List<Row> pending(List<Item> items, List<ReviewVerdict> locals) {
        List<Row> rows = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            rows.add(new Row(items.get(i), locals.get(i), analyzer.localModel(), "PENDING", null));
        }
        return rows;
    }

    /** verdict가 null이면 저장된 로컬 판정을 그대로 두고 재판정만 끝났다고 표시한다 ({@link ReviewAnalyzer#keepLocal}) */
    record Row(Item item, ReviewVerdict verdict, String model, String escalation, String localSentiment) {
    }

    void save(List<Row> all) {
        List<Row> kept = all.stream().filter(r -> r.verdict() == null).toList();
        jdbc.batchUpdate("update review_analysis set escalation = ?, local_sentiment = ?, model = ?, analyzed_at = now()"
                + " where review_id = ?", kept, kept.size(), (ps, r) -> {
                    ps.setString(1, r.escalation());
                    ps.setString(2, r.localSentiment());
                    ps.setString(3, r.model());
                    ps.setLong(4, r.item().reviewId());
                });
        List<Row> rows = all.stream().filter(r -> r.verdict() != null).toList();
        jdbc.batchUpdate("""
                insert into review_analysis (review_id, content_hash, sentiment, score, confidence, ambiguity_reason,
                    aspects, highlights, spoiler, model, prompt_version, escalation, local_sentiment, analyzed_at)
                values (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, now())
                on conflict (review_id) do update set
                    content_hash = excluded.content_hash, sentiment = excluded.sentiment, score = excluded.score,
                    confidence = excluded.confidence, ambiguity_reason = excluded.ambiguity_reason,
                    aspects = excluded.aspects, highlights = excluded.highlights, spoiler = excluded.spoiler,
                    model = excluded.model, prompt_version = excluded.prompt_version,
                    escalation = excluded.escalation, local_sentiment = excluded.local_sentiment, analyzed_at = now()
                """, rows, rows.size(), (ps, r) -> {
                    ReviewVerdict v = r.verdict();
                    ps.setLong(1, r.item().reviewId());
                    ps.setString(2, r.item().contentHash());
                    ps.setString(3, v.sentiment().name());
                    ps.setDouble(4, v.score());
                    ps.setDouble(5, v.confidence());
                    ps.setString(6, v.ambiguityReason() == ReviewVerdict.AmbiguityReason.NONE ? null
                            : v.ambiguityReason().name());
                    ps.setString(7, aspectsJson(v));
                    ps.setArray(8, ps.getConnection().createArrayOf("text", v.highlights().toArray()));
                    ps.setBoolean(9, v.spoiler());
                    ps.setString(10, r.model());
                    ps.setInt(11, ReviewPrompts.REVIEW_PROMPT_VERSION);
                    ps.setString(12, r.escalation());
                    ps.setString(13, r.localSentiment());
                });
    }

    /** {"ACTING": 1, "ENDING": -1} — 같은 측면이 두 번 나오면 마지막 값 */
    private String aspectsJson(ReviewVerdict v) {
        Map<String, Integer> m = new LinkedHashMap<>();
        v.aspects().forEach(a -> m.put(a.aspect().name(), a.polarity()));
        return json.writeValueAsString(m);
    }
}
