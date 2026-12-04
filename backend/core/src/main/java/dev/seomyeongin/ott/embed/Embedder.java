package dev.seomyeongin.ott.embed;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.review.LlmException;
import tools.jackson.databind.JsonNode;

/**
 * 로컬 Ollama /api/embed (기본 bge-m3: 한국어 · 영어 등 다국어, 1024차원).
 * 결과는 길이 1로 정규화해서 돌려준다 → 내적 = 코사인 유사도.
 */
@Component
public class Embedder {

    public static final int DIMENSIONS = 1024;

    private final RestClient http;
    private final String model;
    /** 검색어 임베딩 캐시 (같은 검색어를 다시 칠 때 · 페이지 이동) */
    private final Map<String, float[]> queryCache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > 200;
        }
    });

    @Autowired
    public Embedder(RestClient.Builder builder, OttProperties props,
            @Value("${ott.llm.embedding-model:bge-m3}") String model) {
        this(builder.clone().baseUrl(props.llm().ollamaUrl()).build(), model);
    }

    Embedder(RestClient http, String model) {
        this.http = http;
        this.model = model;
    }

    public String model() {
        return model;
    }

    public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        JsonNode response;
        try {
            response = http.post().uri("/api/embed")
                    .body(Map.of("model", model, "input", texts, "truncate", true))
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new LlmException("Ollama 임베딩 실패 (" + model + "): " + e.getMessage(), e);
        }
        JsonNode list = response == null ? null : response.path("embeddings");
        if (list == null || !list.isArray() || list.size() != texts.size()) {
            throw new LlmException("Ollama 임베딩 응답 개수가 맞지 않음");
        }
        List<float[]> out = new ArrayList<>(texts.size());
        for (JsonNode node : list) {
            if (node.size() != DIMENSIONS) {
                throw new LlmException("임베딩 차원이 " + DIMENSIONS + "이 아님: " + node.size());
            }
            float[] v = new float[DIMENSIONS];
            for (int i = 0; i < DIMENSIONS; i++) {
                v[i] = (float) node.get(i).asDouble();
            }
            out.add(Vectors.normalize(v));
        }
        return out;
    }

    /** 검색어 하나 (캐시) */
    public float[] embedQuery(String query) {
        String key = query.strip().toLowerCase();
        float[] cached = queryCache.get(key);
        if (cached != null) {
            return cached;
        }
        float[] v = embed(List.of(query.strip())).getFirst();
        queryCache.put(key, v);
        return v;
    }
}
