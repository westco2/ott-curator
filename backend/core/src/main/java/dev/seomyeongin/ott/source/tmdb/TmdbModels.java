package dev.seomyeongin.ott.source.tmdb;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** TMDB 목록형 응답 DTO. 작품 상세는 영화/드라마 구조가 달라 {@link TmdbDetailMapper}가 JSON 트리로 해석한다. */
public final class TmdbModels {

    private TmdbModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProviderList(List<ProviderItem> results) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProviderItem(
            @JsonProperty("provider_id") int providerId,
            @JsonProperty("provider_name") String providerName,
            @JsonProperty("logo_path") String logoPath,
            @JsonProperty("display_priorities") Map<String, Integer> displayPriorities) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DiscoverPage(
            int page,
            @JsonProperty("total_pages") int totalPages,
            @JsonProperty("total_results") int totalResults,
            List<DiscoverItem> results) {
    }

    /** 영화는 title/release_date, 드라마는 name/first_air_date */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DiscoverItem(
            int id,
            String title,
            String name,
            @JsonProperty("poster_path") String posterPath,
            double popularity) {

        public String displayTitle() {
            return title != null ? title : name;
        }
    }
}
