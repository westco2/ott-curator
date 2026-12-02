package dev.seomyeongin.ott.config;

import java.nio.file.Path;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ott")
public record OttProperties(
        boolean commercialMode,
        Admin admin,
        Tmdb tmdb,
        Imdb imdb,
        Schedule schedule) {

    public record Admin(String username, String password) {
    }

    public record Tmdb(
            String apiKey,
            String baseUrl,
            String region,
            String language,
            int requestsPerSecond,
            int maxRetries,
            List<String> providerNames,
            String monetizationTypes,
            int maxPagesPerQuery,
            int detailRefreshDays) {

        public boolean hasApiKey() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    public record Imdb(boolean enabled, String ratingsUrl, String episodesUrl, Path dataDir) {
    }

    public record Schedule(boolean enabled, String tmdbCron, String imdbCron, String normalizeCron) {
    }

    /** IMDb 공식 데이터셋은 비상업용 라이선스라 상업 모드에서는 쓰지 않는다. */
    public boolean imdbAllowed() {
        return imdb.enabled() && !commercialMode;
    }
}
