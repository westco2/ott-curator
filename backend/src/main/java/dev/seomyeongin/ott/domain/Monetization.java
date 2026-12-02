package dev.seomyeongin.ott.domain;

import java.util.Locale;
import java.util.Optional;

/** TMDB watch/providers 응답의 제공 방식 키 (flatrate, free, ads, rent, buy) */
public enum Monetization {
    FLATRATE, FREE, ADS, RENT, BUY;

    public static Optional<Monetization> fromTmdbKey(String key) {
        try {
            return Optional.of(valueOf(key.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();   // "link" 같은 제공 방식이 아닌 키
        }
    }

    public String tmdbKey() {
        return name().toLowerCase(Locale.ROOT);
    }
}
