package dev.seomyeongin.ott.review;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;

import dev.seomyeongin.ott.config.OttProperties;

/**
 * Claude (공식 Java SDK). 응답 형식은 결과 레코드 클래스에서 만든 JSON Schema로 강제한다 (structured outputs).
 * API 키가 없으면 {@link #available()}이 false이고, 호출하는 쪽이 로컬 결과로 대신한다.
 */
@Component
public class ClaudeLlm implements StructuredLlm {

    private final Optional<AnthropicClient> client;

    public ClaudeLlm(OttProperties props) {
        this.client = props.llm().hasAnthropicKey()
                ? Optional.of(AnthropicOkHttpClient.builder().apiKey(props.llm().anthropicApiKey()).build())
                : Optional.empty();
    }

    @Override
    public <T> T generate(LlmRequest<T> request) {
        AnthropicClient c = client.orElseThrow(() -> new LlmException("ANTHROPIC_API_KEY가 없어 Claude를 쓸 수 없음"));
        StructuredMessageCreateParams<T> params = MessageCreateParams.builder()
                .model(request.model())
                .maxTokens(request.maxTokens())
                .system(request.system())
                .outputConfig(request.type())
                .addUserMessage(request.user())
                .build();
        StructuredMessage<T> response;
        try {
            response = c.messages().create(params);
        } catch (AnthropicException e) {
            throw new LlmException("Claude 호출 실패 (" + request.model() + "): " + e.getMessage(), e);
        }
        if (response.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
            throw new LlmException("Claude가 응답을 거절함 (" + request.model() + ")");
        }
        if (response.stopReason().filter(StopReason.MAX_TOKENS::equals).isPresent()) {
            throw new LlmException("Claude 응답이 토큰 한도에서 잘림 (max_tokens=" + request.maxTokens() + ")");
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .findFirst()
                .map(text -> text.text())
                .orElseThrow(() -> new LlmException("Claude 응답에 텍스트가 없음"));
    }

    @Override
    public boolean available() {
        return client.isPresent();
    }

    @Override
    public String name() {
        return "claude";
    }
}
