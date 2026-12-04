package dev.seomyeongin.ott.review;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 리뷰 분석 · 한줄평 프롬프트와 Ollama용 JSON Schema.
 * 프롬프트를 바꾸면 {@link #REVIEW_PROMPT_VERSION}을 올린다 → 다음 실행에서 모든 리뷰를 다시 분석한다.
 */
public final class ReviewPrompts {

    /** 2: 의견 없음(NONE) 추가, 가벼운 단점이 붙은 호평은 POSITIVE로 (재판정 모델이 혼합으로 깎던 문제) */
    public static final int REVIEW_PROMPT_VERSION = 2;

    public static final String REVIEW_SYSTEM = """
            너는 영화 · 드라마 리뷰 감성 분석기다. 리뷰는 영어 등 여러 언어일 수 있다.
            [리뷰 N]으로 구분된 각 리뷰마다 결과를 하나씩 만들고, index에 N을 넣는다.

            - sentiment: POSITIVE | NEGATIVE | MIXED | NONE
              - 전체적으로 호평 · 추천이면 POSITIVE. "조금 느리지만 좋다", "길지만 볼 만하다"처럼 가벼운 단점이 붙어도 POSITIVE.
                별점이 3.5/5, 7/10, B- 이상이면 대개 POSITIVE.
              - 전체적으로 혹평이면 NEGATIVE. 칭찬이 한두 마디 섞여도 결론이 부정이면 NEGATIVE.
              - 장점과 단점이 정말 비슷한 비중이거나 "그저 그렇다 · 무난하다"가 결론이면 MIXED.
              - 작품에 대한 평가가 없으면 NONE: 줄거리 · 시놉시스만 소개, 블로그 · 팟캐스트 홍보 링크, 노래 가사,
                작품과 관계없는 이야기, 스팸. 이때 score는 0, aspects와 highlights는 비운다.
            - score: -1.0(매우 부정) ~ 1.0(매우 긍정)
            - confidence: 판단 확신도 0~1. 반어법, 아주 짧은 리뷰, 작품을 모르면 이해하기 어려운 맥락이면 낮게 준다.
            - ambiguityReason: 모호하면 SARCASM | MIXED | TOO_SHORT | CONTEXT, 아니면 NONE
            - aspects: 리뷰가 실제로 언급한 측면만 넣는다. ACTING(연기) STORY(이야기 · 각본) DIRECTION(연출 · 편집 · 완급)
              VISUALS(영상미 · 미술 · CG) MUSIC(음악 · 음향) ENDING(결말). polarity는 1 호평, 0 중립, -1 혹평.
            - highlights: 리뷰의 핵심 의견을 한국어로 짧게(25자 안팎) 바꿔 쓴 것, 최대 2개. 원문을 그대로 옮기지 않는다.
            - spoiler: 줄거리의 핵심 반전이나 결말을 드러내면 true

            반어법 주의: "2시간 순삭… 내 인생에서", "불면증 있는 분께 추천"처럼 칭찬 형식이지만 실제로는 부정인 표현이 있다.
            별점(예: 3/10, ★★)이 적혀 있으면 판단에 반영한다.
            """;

    public static final String SUMMARY_SYSTEM = """
            너는 OTT 작품 큐레이터다. 주어진 작품 정보와 리뷰 분석 결과만 근거로 한국어 소개를 쓴다.
            - oneLiner: 작품의 매력을 담은 한 줄 평 (40자 이내, 마침표 없이)
            - pros: 장점 3개, cons: 단점 2개 (각각 짧은 명사구). 리뷰가 부족하면 줄거리 · 장르에서 짐작되는 특징으로 쓰되 단정하지 않는다.
            - recommendFor / notFor: "이런 분께 추천", "이런 분께는 비추천" 한 문장씩
            - consensus: 리뷰 여론 요약 한 문장 (예: "호평이 압도적이지만 결말은 호불호가 갈림").
              리뷰가 부족하면 "아직 리뷰가 많지 않음"이라고 쓴다.
            규칙: 리뷰 원문을 그대로 인용하지 않는다. 결말이나 반전을 누설하지 않는다. 주어진 정보에 없는 사실(수상 · 흥행 등)을 지어내지 않는다.
            """;

    private ReviewPrompts() {
    }

    /** {@link ReviewVerdict.Batch}와 같은 모양의 JSON Schema */
    public static Map<String, Object> reviewBatchSchema() {
        Map<String, Object> aspect = object(Map.of(
                "aspect", enumOf(ReviewVerdict.Aspect.values()),
                "polarity", Map.of("type", "integer", "enum", List.of(-1, 0, 1))));
        Map<String, Object> verdict = object(ordered(
                "index", Map.of("type", "integer"),
                "sentiment", enumOf(ReviewVerdict.Sentiment.values()),
                "score", Map.of("type", "number"),
                "confidence", Map.of("type", "number"),
                "ambiguityReason", enumOf(ReviewVerdict.AmbiguityReason.values()),
                "aspects", Map.of("type", "array", "items", aspect),
                "highlights", Map.of("type", "array", "items", Map.of("type", "string")),
                "spoiler", Map.of("type", "boolean")));
        return object(Map.of("results", Map.of("type", "array", "items", verdict)));
    }

    /** {@link TitleSummary}와 같은 모양의 JSON Schema */
    public static Map<String, Object> summarySchema() {
        Map<String, Object> strings = Map.of("type", "array", "items", Map.of("type", "string"));
        return object(ordered(
                "oneLiner", Map.of("type", "string"),
                "pros", strings,
                "cons", strings,
                "recommendFor", Map.of("type", "string"),
                "notFor", Map.of("type", "string"),
                "consensus", Map.of("type", "string")));
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties, "required", List.copyOf(properties.keySet()),
                "additionalProperties", false);
    }

    private static Map<String, Object> enumOf(Enum<?>[] values) {
        return Map.of("type", "string", "enum", Arrays.stream(values).map(Enum::name).toList());
    }

    private static Map<String, Object> ordered(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
