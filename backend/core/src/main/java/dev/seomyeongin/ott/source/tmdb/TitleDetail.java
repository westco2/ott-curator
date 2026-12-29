package dev.seomyeongin.ott.source.tmdb;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import dev.seomyeongin.ott.domain.Monetization;
import dev.seomyeongin.ott.domain.TitleType;

/**
 * TMDB 상세 응답(append_to_response 포함)을 영화 · 드라마 공통 형태로 바꾼 결과.
 * {@code notFound}면 TMDB에서 삭제된 작품이다.
 */
public record TitleDetail(
        long titleId,
        TitleType type,
        int tmdbId,
        boolean notFound,
        String imdbId,
        String titleKo,
        String originalTitle,
        String titleEn,
        String originalLanguage,
        String overview,
        LocalDate releaseDate,
        Integer runtimeMinutes,
        Integer seasonCount,
        Integer episodeCount,
        String posterPath,
        String backdropPath,
        List<String> originCountries,
        Double popularity,
        Double voteAverage,
        Integer voteCount,
        List<Named> genres,
        List<Named> keywords,
        List<Credit> credits,
        List<ProviderOffer> providers,
        List<Review> reviews,
        List<Season> seasons) {

    public record Named(int id, String name) {
    }

    public record Credit(int personId, String name, String profilePath, Role role, int order, String character) {
        public enum Role { DIRECTOR, CREATOR, CAST }
    }

    public record ProviderOffer(int providerId, Monetization monetization) {
    }

    /** TMDB 시즌 요약. voteAverage는 투표가 없으면 null (TMDB는 0.0을 준다) */
    public record Season(int number, String name, LocalDate airDate, Integer episodeCount, Double voteAverage) {
    }

    public record Review(String externalId, String author, String content, String url, Instant createdAt) {
    }

    public static TitleDetail notFound(long titleId, TitleType type, int tmdbId) {
        return new TitleDetail(titleId, type, tmdbId, true, null, null, null, null, null, null, null, null, null, null,
                null, null, List.of(), null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
