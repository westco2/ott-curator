package dev.seomyeongin.ott.review;

import java.util.Map;

/**
 * 구조화 출력(JSON) 요청. Ollama는 {@code schema}(JSON Schema)를 쓰고,
 * Claude SDK는 {@code type} 클래스에서 스키마를 직접 만든다. 두 스키마가 같은 모양이어야 한다.
 */
public record LlmRequest<T>(String model, String system, String user, Class<T> type, Map<String, Object> schema,
        long maxTokens) {
}
