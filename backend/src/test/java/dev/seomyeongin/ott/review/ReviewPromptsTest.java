package dev.seomyeongin.ott.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Ollama용으로 손으로 쓴 JSON Schema가 결과 레코드(Claude SDK가 스키마를 만드는 원본)와 어긋나지 않는지 */
class ReviewPromptsTest {

    @Test
    @SuppressWarnings("unchecked")
    void 리뷰_스키마가_ReviewVerdict와_같은_필드를_요구한다() {
        Map<String, Object> batch = ReviewPrompts.reviewBatchSchema();
        Map<String, Object> results = (Map<String, Object>) ((Map<String, Object>) batch.get("properties")).get("results");
        Map<String, Object> verdict = (Map<String, Object>) results.get("items");

        assertThat((List<String>) verdict.get("required")).containsExactlyInAnyOrderElementsOf(names(ReviewVerdict.class));
        Map<String, Object> aspect = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) verdict
                .get("properties")).get("aspects")).get("items");
        assertThat((List<String>) aspect.get("required"))
                .containsExactlyInAnyOrderElementsOf(names(ReviewVerdict.AspectOpinion.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void 한줄평_스키마가_TitleSummary와_같은_필드를_요구한다() {
        assertThat((List<String>) ReviewPrompts.summarySchema().get("required"))
                .containsExactlyInAnyOrderElementsOf(names(TitleSummary.class));
    }

    private static List<String> names(Class<?> record) {
        return Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).toList();
    }
}
