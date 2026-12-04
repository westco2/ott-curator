package dev.seomyeongin.ott.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;


class OllamaLlmTest {

    MockRestServiceServer server;
    OllamaLlm ollama;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        ollama = new OllamaLlm(builder.baseUrl("http://localhost:11434").build());
    }

    record Out(String word) {
    }

    LlmRequest<Out> request() {
        return new LlmRequest<>("gemma4:26b", "sys", "hello", Out.class, Map.of("type", "object"), 100);
    }

    @Test
    void 스키마를_format으로_보내고_content를_결과_타입으로_읽는다() {
        server.expect(requestTo("http://localhost:11434/api/chat"))
                .andExpect(jsonPath("$.model").value("gemma4:26b"))
                .andExpect(jsonPath("$.format.type").value("object"))
                .andExpect(jsonPath("$.think").value(false))
                .andExpect(jsonPath("$.messages[1].content").value("hello"))
                .andRespond(withSuccess("""
                        {"message": {"role": "assistant", "content": "{\\"word\\": \\"hi\\"}"}, "done_reason": "stop"}
                        """, MediaType.APPLICATION_JSON));

        assertThat(ollama.generate(request())).isEqualTo(new Out("hi"));
        server.verify();
    }

    @Test
    void 잘린_응답_깨진_JSON_서버_오류는_LlmException() {
        server.expect(requestTo("http://localhost:11434/api/chat")).andRespond(withSuccess(
                "{\"message\": {\"content\": \"{\\\"word\"}, \"done_reason\": \"length\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://localhost:11434/api/chat")).andRespond(withSuccess(
                "{\"message\": {\"content\": \"not json\"}, \"done_reason\": \"stop\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://localhost:11434/api/chat")).andRespond(withServerError());

        for (String expected : List.of("잘림", "형식", "호출 실패")) {
            assertThatThrownBy(() -> ollama.generate(request())).isInstanceOf(LlmException.class)
                    .hasMessageContaining(expected);
        }
    }
}
