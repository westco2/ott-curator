package dev.seomyeongin.ott.embed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import dev.seomyeongin.ott.review.LlmException;

class EmbedderTest {

    MockRestServiceServer server;
    Embedder embedder;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        embedder = new Embedder(builder.baseUrl("http://localhost:11434").build(), "bge-m3");
    }

    /** 1024차원, 앞의 두 값만 a, b */
    static String vector(double a, double b) {
        List<String> v = new java.util.ArrayList<>(Collections.nCopies(Embedder.DIMENSIONS, "0"));
        v.set(0, String.valueOf(a));
        v.set(1, String.valueOf(b));
        return "[" + String.join(",", v) + "]";
    }

    @Test
    void 여러_글을_한번에_보내고_길이_1로_정규화한다() {
        server.expect(requestTo("http://localhost:11434/api/embed"))
                .andExpect(jsonPath("$.model").value("bge-m3"))
                .andExpect(jsonPath("$.input[1]").value("둘"))
                .andRespond(withSuccess("{\"embeddings\":[" + vector(3, 4) + "," + vector(0, 2) + "]}", MediaType.APPLICATION_JSON));
        List<float[]> out = embedder.embed(List.of("하나", "둘"));
        assertThat(out.get(0)[0]).isEqualTo(0.6f);
        assertThat(out.get(0)[1]).isEqualTo(0.8f);
        assertThat(out.get(1)[1]).isEqualTo(1f);
    }

    @Test
    void 검색어는_캐시한다() {
        server.expect(ExpectedCount.once(), requestTo("http://localhost:11434/api/embed"))
                .andRespond(withSuccess("{\"embeddings\":[" + vector(1, 0) + "]}", MediaType.APPLICATION_JSON));
        float[] a = embedder.embedQuery("비 오는 날");
        float[] b = embedder.embedQuery("  비 오는 날 ");
        assertThat(b).isSameAs(a);
        server.verify();
    }

    @Test
    void 개수나_차원이_다르면_실패() {
        server.expect(requestTo("http://localhost:11434/api/embed"))
                .andRespond(withSuccess("{\"embeddings\":[[0.1, 0.2]]}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> embedder.embed(List.of("x"))).isInstanceOf(LlmException.class);
    }

    @Test
    void pgvector_문자열_왕복() {
        float[] v = { 0.5f, -0.25f, 1f };
        assertThat(Vectors.parse(Vectors.literal(v))).containsExactly(0.5f, -0.25f, 1f);
    }
}
