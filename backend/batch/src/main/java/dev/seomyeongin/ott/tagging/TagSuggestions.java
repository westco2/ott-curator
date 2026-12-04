package dev.seomyeongin.ott.tagging;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** LLM이 고른 태그 (정해진 목록의 code만) */
public record TagSuggestions(List<Item> tags) {

    public record Item(
            @JsonPropertyDescription("태그 목록의 code") String code,
            @JsonPropertyDescription("확신도 0~1") double confidence) {
    }
}
