package dev.seomyeongin.ott.config;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ott")
public record OttProperties(
        boolean commercialMode,
        Admin admin,
        Tmdb tmdb,
        Imdb imdb,
        Schedule schedule,
        Llm llm,
        Review review) {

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
            int detailRefreshDays,
            ConnectRetry connectRetry) {

        public Tmdb {
            connectRetry = connectRetry == null ? ConnectRetry.NONE : connectRetry;
        }

        public boolean hasApiKey() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    public record Imdb(boolean enabled, String ratingsUrl, String episodesUrl, Path dataDir, ConnectRetry connectRetry) {

        public Imdb {
            connectRetry = connectRetry == null ? ConnectRetry.NONE : connectRetry;
        }
    }

    /**
     * 연결 자체가 안 될 때(인터넷 끊김 · DNS 실패 · 연결 거부) 다시 시도하기 전에 기다릴 간격들. 개수가 곧 재시도 횟수.
     * 비어 있으면(기본) 따로 두지 않는다. 웹 서버가 사용자 요청을 오래 붙잡지 않도록 작업 서버 설정에서만 켠다.
     */
    public record ConnectRetry(List<Duration> waits) {

        public static final ConnectRetry NONE = new ConnectRetry(List.of());

        public ConnectRetry {
            waits = waits == null ? List.of() : List.copyOf(waits);
        }

        /** 상태 코드 없이 연결 단계에서 난 오류인가 (다른 예외에 감싸여 와도 원인을 따라가 본다) */
        public static boolean isConnectFailure(Throwable e) {
            int depth = 0;
            for (Throwable t = e; t != null && depth++ < 16; t = t.getCause()) {
                if (t instanceof ConnectException || t instanceof NoRouteToHostException
                        || t instanceof UnknownHostException || t instanceof UnresolvedAddressException
                        || t instanceof HttpConnectTimeoutException
                        || (t.getMessage() != null && t.getMessage().contains("Network is unreachable"))) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 새벽 파이프라인: pipelineAt 이후 그날 한 번 (놓쳤으면 작업 서버가 켜질 때 따라잡는다) */
    public record Schedule(boolean enabled, java.time.LocalTime pipelineAt) {
    }

    /**
     * LLM 설정. 리뷰 분류는 로컬 Gemma가 하고, 확신도가 낮은 리뷰만 다른 모델이 다시 판정한다.
     * 재판정 기본은 로컬 Qwen(OLLAMA). CLAUDE로 바꾸면 Claude가 맡고, API 키가 없으면 PENDING으로 남겨 두었다가 키가 생기면 처리한다.
     */
    public record Llm(
            String ollamaUrl,
            java.time.Duration ollamaTimeout,
            String anthropicApiKey,
            String reviewModel,           // 로컬 리뷰 분류 모델
            String escalationModel,       // 재판정 모델 (escalation이 OLLAMA면 Ollama 모델, CLAUDE면 Claude 모델)
            Escalation escalation,
            double escalationThreshold,   // 이 확신도 미만이면 재판정
            SummaryProvider summaryProvider,
            String summaryClaudeModel,
            String summaryOllamaModel) {

        public enum Escalation { OLLAMA, CLAUDE, NONE }

        /** AUTO: Claude 키가 있으면 Claude, 없으면 Ollama */
        public enum SummaryProvider { AUTO, CLAUDE, OLLAMA }

        public boolean hasAnthropicKey() {
            return anthropicApiKey != null && !anthropicApiKey.isBlank();
        }
    }

    public record Review(
            int minLength,             // 이보다 짧은 리뷰는 분석에서 뺀다
            int maxPerTitle,           // 작품당 최근 리뷰 몇 개까지 분석할지
            int maxChars,              // 프롬프트에 넣을 리뷰 최대 글자 수 (아주 긴 리뷰만 자름)
            int batchSize,             // 한 프롬프트에 묶을 리뷰 수 (로컬 모델은 한 번에 하나씩 처리하므로 묶어서 보낸다)
            int summaryMinReviews,     // 이보다 적으면 "리뷰 부족" 한줄평
            int summaryMaxPerRun) {    // 한 번 실행에 만들 한줄평 수 (비용 제한)
    }

    /** IMDb 공식 데이터셋은 비상업용 라이선스라 상업 모드에서는 쓰지 않는다. */
    public boolean imdbAllowed() {
        return imdb.enabled() && !commercialMode;
    }
}
