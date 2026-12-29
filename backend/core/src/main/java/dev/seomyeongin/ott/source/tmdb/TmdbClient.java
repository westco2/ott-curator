package dev.seomyeongin.ott.source.tmdb;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.ConnectRetry;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverPage;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.ProviderList;
import tools.jackson.databind.JsonNode;

/**
 * TMDB API v3 클라이언트.
 * <ul>
 *   <li>초당 요청 수 제한 (여러 스레드 공유)</li>
 *   <li>429 · 5xx · 네트워크 오류는 지수 백오프로 재시도, 4xx는 바로 실패</li>
 *   <li>연결 자체가 안 될 때는 connect-retry.waits가 있으면 그 간격으로 더 길게 기다린다 (작업 서버만 켠다)</li>
 *   <li>v3 API 키(쿼리 파라미터)와 v4 읽기 토큰(Bearer) 모두 지원</li>
 * </ul>
 */
@Component
public class TmdbClient {

    private static final Logger log = LoggerFactory.getLogger(TmdbClient.class);
    private static final String DETAIL_APPEND = "external_ids,keywords,watch/providers,translations";

    private final RestClient restClient;
    private final OttProperties.Tmdb props;
    private final RateLimiter rateLimiter;
    private final boolean bearer;

    public TmdbClient(RestClient.Builder builder, OttProperties ottProperties) {
        this.props = ottProperties.tmdb();
        this.rateLimiter = new RateLimiter(props.requestsPerSecond());
        String key = props.apiKey() == null ? "" : props.apiKey().trim();
        this.bearer = key.length() > 40;   // v4 토큰은 긴 JWT, v3 키는 32자
        this.restClient = builder
                .baseUrl(props.baseUrl())
                .defaultHeaders(h -> {
                    if (bearer) {
                        h.setBearerAuth(key);
                    }
                })
                .build();
    }

    /** 해당 지역에서 볼 수 있는 OTT 목록 */
    public ProviderList watchProviders(TitleType type) {
        return get("/watch/providers/" + type.tmdbPath(), Map.of("watch_region", props.region(),
                "language", props.language()), ProviderList.class);
    }

    /** 특정 OTT에서 볼 수 있는 작품 목록 (인기순) */
    public DiscoverPage discover(TitleType type, int providerId, int page) {
        return get("/discover/" + type.tmdbPath(), Map.of(
                "watch_region", props.region(),
                "with_watch_providers", String.valueOf(providerId),
                "with_watch_monetization_types", props.monetizationTypes(),
                "language", props.language(),
                "sort_by", "popularity.desc",
                "page", String.valueOf(page)), DiscoverPage.class);
    }

    /** 제목 검색 (한국어·영어·원제 등 여러 언어 제목에 걸림) */
    public DiscoverPage search(TitleType type, String query) {
        return search(type, query, 1);
    }

    public DiscoverPage search(TitleType type, String query, int page) {
        return get("/search/" + type.tmdbPath(), Map.of("query", query, "language", props.language(),
                "include_adult", "false", "page", String.valueOf(page)), DiscoverPage.class);
    }

    /** 영어 제목 검색 (넷플릭스 TOP 10 제목은 영어라, 결과의 title/name도 영어로 받아 정확히 같은지 비교한다) */
    public JsonNode searchEnglish(TitleType type, String query, int page) {
        return get("/search/" + type.tmdbPath(), Map.of("query", query, "language", "en-US",
                "include_adult", "false", "page", String.valueOf(page)), JsonNode.class);
    }

    /** 나라별로 다른 제목 (영화는 titles[], 드라마는 results[]) */
    public JsonNode alternativeTitles(TitleType type, int tmdbId) {
        return get("/" + type.tmdbPath() + "/" + tmdbId + "/alternative_titles", Map.of(), JsonNode.class);
    }

    /** 작품 상세 · 키워드 · 출연진 · OTT · 나라별 제목을 한 번에 */
    public JsonNode detail(TitleType type, int tmdbId) {
        String credits = type == TitleType.MOVIE ? "credits" : "aggregate_credits";
        return get("/" + type.tmdbPath() + "/" + tmdbId, Map.of(
                "language", props.language(),
                "append_to_response", DETAIL_APPEND + "," + credits), JsonNode.class);
    }

    /**
     * 작품 리뷰 첫 페이지(최대 20건). language를 붙이면 그 언어로 쓴 리뷰만 오는데 TMDB 리뷰는 대부분 영어라
     * 상세 요청(ko-KR)에 append하지 않고 언어 없이 따로 요청한다.
     */
    public JsonNode reviews(TitleType type, int tmdbId) {
        return get("/" + type.tmdbPath() + "/" + tmdbId + "/reviews", Map.of("page", "1"), JsonNode.class);
    }

    /** 작품 전체 출연 · 제작진. 영화는 credits, 드라마는 시즌 전체를 합친 aggregate_credits */
    public JsonNode credits(TitleType type, int tmdbId) {
        String path = type == TitleType.MOVIE ? "/movie/" + tmdbId + "/credits" : "/tv/" + tmdbId + "/aggregate_credits";
        return get(path, Map.of("language", props.language()), JsonNode.class);
    }

    /** 사람 정보 + 출연 · 참여한 모든 작품(combined_credits: 영화와 드라마를 함께) */
    public JsonNode person(int personId) {
        return get("/person/" + personId, Map.of("language", props.language(), "append_to_response", "combined_credits"),
                JsonNode.class);
    }

    private <T> T get(String path, Map<String, String> params, Class<T> type) {
        return withRetry(path, () -> restClient.get()
                .uri(b -> buildUri(b, path, params))
                .retrieve()
                .body(type));
    }

    private URI buildUri(UriBuilder b, String path, Map<String, String> params) {
        b.path(path);
        params.forEach(b::queryParam);
        if (!bearer && props.hasApiKey()) {
            b.queryParam("api_key", props.apiKey().trim());
        }
        return b.build();
    }

    private <T> T withRetry(String path, Supplier<T> call) {
        int attempt = 0;
        int connectAttempt = 0;
        while (true) {
            rateLimiter.acquire();
            try {
                return call.get();
            } catch (RestClientResponseException e) {
                HttpStatusCode status = e.getStatusCode();
                boolean retryable = status.value() == 429 || status.is5xxServerError();
                if (!retryable || attempt >= props.maxRetries()) {
                    throw new TmdbApiException(status.value(), "TMDB " + status.value() + " " + path);
                }
                backoff(path, ++attempt, retryAfter(e), status.value());
            } catch (ResourceAccessException e) {
                List<Duration> connectWaits = props.connectRetry().waits();
                if (!connectWaits.isEmpty() && ConnectRetry.isConnectFailure(e)) {
                    if (connectAttempt >= connectWaits.size()) {
                        throw new TmdbApiException("TMDB 연결 실패 " + path, e);
                    }
                    Duration wait = connectWaits.get(connectAttempt++);
                    log.warn("TMDB {} 연결 안 됨, 재시도 {}/{} ({}ms 후): {}", path, connectAttempt, connectWaits.size(),
                            wait.toMillis(), e.getMessage());
                    sleep(path, wait);
                } else if (attempt >= props.maxRetries()) {
                    throw new TmdbApiException("TMDB 연결 실패 " + path, e);
                } else {
                    backoff(path, ++attempt, null, -1);
                }
            }
        }
    }

    private static Duration retryAfter(RestClientResponseException e) {
        String header = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getFirst("Retry-After");
        try {
            return header == null ? null : Duration.ofSeconds(Long.parseLong(header.trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void backoff(String path, int attempt, Duration retryAfter, int status) {
        Duration wait = retryAfter != null ? retryAfter : Duration.ofMillis(500L * (1L << (attempt - 1)));
        log.warn("TMDB {} 재시도 {}/{} ({}ms 후, status={})", path, attempt, props.maxRetries(), wait.toMillis(), status);
        sleep(path, wait);
    }

    private static void sleep(String path, Duration wait) {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new TmdbApiException("재시도 대기 중 중단됨 " + path, ie);
        }
    }

    public String region() {
        return props.region();
    }
}
