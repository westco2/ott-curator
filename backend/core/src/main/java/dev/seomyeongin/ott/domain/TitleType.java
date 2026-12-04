package dev.seomyeongin.ott.domain;

public enum TitleType {
    MOVIE("movie"),
    TV("tv");

    private final String tmdbPath;

    TitleType(String tmdbPath) {
        this.tmdbPath = tmdbPath;
    }

    /** TMDB URL 경로 조각 (/movie/{id}, /tv/{id}) */
    public String tmdbPath() {
        return tmdbPath;
    }
}
