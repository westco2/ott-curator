package dev.seomyeongin.ott.review;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 리뷰 하나의 분석 결과 (설계 5-2). Ollama와 Claude 응답을 모두 이 형태로 받는다.
 * 구조화 출력 스키마가 단순하도록 null 대신 NONE, 측면은 "언급된 것만" 목록으로 받는다.
 */
public record ReviewVerdict(
        @JsonPropertyDescription("프롬프트의 [리뷰 N] 번호") int index,
        Sentiment sentiment,
        @JsonPropertyDescription("-1.0(매우 부정) ~ 1.0(매우 긍정)") double score,
        @JsonPropertyDescription("판단 확신도 0~1. 반어, 너무 짧음, 맥락 부족이면 낮게") double confidence,
        AmbiguityReason ambiguityReason,
        @JsonPropertyDescription("리뷰가 실제로 언급한 측면만") List<AspectOpinion> aspects,
        @JsonPropertyDescription("핵심 의견을 원문을 베끼지 말고 한국어로 짧게 바꿔 쓴 것, 최대 2개") List<String> highlights,
        @JsonPropertyDescription("줄거리 핵심이나 결말을 누설하면 true") boolean spoiler) {

    /** NONE: 의견 없음 (줄거리 소개 · 홍보 · 관계없는 글). 집계에서 뺀다 */
    public enum Sentiment { POSITIVE, NEGATIVE, MIXED, NONE }

    public enum AmbiguityReason { NONE, SARCASM, MIXED, TOO_SHORT, CONTEXT }

    public enum Aspect { ACTING, STORY, DIRECTION, VISUALS, MUSIC, ENDING }

    public record AspectOpinion(
            Aspect aspect,
            @JsonPropertyDescription("1 호평, 0 중립, -1 혹평") int polarity) {
    }

    /** 여러 리뷰를 한 프롬프트로 보낼 때의 응답 */
    public record Batch(List<ReviewVerdict> results) {
    }
}
