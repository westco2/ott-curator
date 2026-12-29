package dev.seomyeongin.ott.review;

import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import dev.seomyeongin.ott.config.OttProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 로컬 Ollama /api/chat. format에 JSON Schema를 넣어 출력 형식을 강제한다. */
@Component
public class OllamaLlm implements StructuredLlm {

    private final RestClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    @org.springframework.beans.factory.annotation.Autowired
    public OllamaLlm(RestClient.Builder builder, OttProperties props) {
        this(builder.clone().baseUrl(props.llm().ollamaUrl()).requestFactory(requestFactory(props)).build());
    }

    /** 테스트용: 이미 만든 RestClient(가짜 서버에 연결된 것)를 쓴다 */
    OllamaLlm(RestClient http) {
        this.http = http;
    }

    private static JdkClientHttpRequestFactory requestFactory(OttProperties props) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newHttpClient());
        factory.setReadTimeout(props.llm().ollamaTimeout());   // 큰 모델은 응답 하나에 수십 초
        return factory;
    }

    @Override
    public <T> T generate(LlmRequest<T> request) {
        Map<String, Object> body = Map.of(
                "model", request.model(),
                "stream", false,
                "think", false,
                "format", request.schema(),
                "options", Map.of("temperature", 0, "num_predict", request.maxTokens()),
                "messages", List.of(
                        Map.of("role", "system", "content", request.system()),
                        Map.of("role", "user", "content", request.user())));
        JsonNode response;
        try {
            response = http.post().uri("/api/chat").body(body).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new LlmException("Ollama 호출 실패 (" + request.model() + "): " + e.getMessage(), e);
        }
        if (response == null || !response.path("message").path("content").isString()) {
            throw new LlmException("Ollama 응답에 message.content가 없음");
        }
        if ("length".equals(response.path("done_reason").asString(""))) {
            throw new LlmException("Ollama 응답이 토큰 한도에서 잘림 (num_predict=" + request.maxTokens() + ")");
        }
        try {
            return json.readValue(response.path("message").path("content").asString(), request.type());
        } catch (JacksonException e) {
            throw new LlmException("Ollama 응답이 형식에 맞지 않음: " + e.getOriginalMessage(), e);
        }
    }

    @Override
    public boolean available() {
        return true;
    }

    /** 이 모델을 지금 쓸 수 없는 이유 (모델을 받아 두지 않았거나 Ollama가 꺼져 있음). 쓸 수 있으면 비어 있다 */
    public Optional<String> problem(String model) {
        try {
            http.post().uri("/api/show").body(Map.of("model", model)).retrieve().toBodilessEntity();
            return Optional.empty();
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.of("모델 " + model + " 없음 (ollama pull " + model + ")");
        } catch (RestClientException e) {
            return Optional.of("Ollama에 연결하지 못함");
        }
    }

    @Override
    public String name() {
        return "ollama";
    }
}
