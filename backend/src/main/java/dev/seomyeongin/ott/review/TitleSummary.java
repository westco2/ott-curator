package dev.seomyeongin.ott.review;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** 작품별 AI 한줄평 (설계 5-4) */
public record TitleSummary(
        @JsonPropertyDescription("40자 이내 한 줄 평") String oneLiner,
        @JsonPropertyDescription("장점 3개") List<String> pros,
        @JsonPropertyDescription("단점 2개") List<String> cons,
        String recommendFor,
        String notFor,
        @JsonPropertyDescription("리뷰 여론 요약 한 문장") String consensus) {
}
