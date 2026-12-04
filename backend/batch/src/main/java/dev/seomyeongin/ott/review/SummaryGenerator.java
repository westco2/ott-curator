package dev.seomyeongin.ott.review;

import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.Llm.SummaryProvider;

/** 작품별 AI 한줄평 (설계 5-4). 기본은 Claude Sonnet, 키가 없으면 로컬 Gemma 31B. */
@Service
public class SummaryGenerator {

    private final OllamaLlm local;
    private final ClaudeLlm claude;
    private final OttProperties.Llm llm;

    public SummaryGenerator(OllamaLlm local, ClaudeLlm claude, OttProperties props) {
        this.local = local;
        this.claude = claude;
        this.llm = props.llm();
    }

    public record Generated(TitleSummary summary, String model) {
    }

    public Generated generate(String prompt) {
        boolean useClaude = switch (llm.summaryProvider()) {
            case CLAUDE -> true;
            case OLLAMA -> false;
            case AUTO -> claude.available();
        };
        StructuredLlm client = useClaude ? claude : local;
        String model = useClaude ? llm.summaryClaudeModel() : llm.summaryOllamaModel();
        TitleSummary s = client.generate(new LlmRequest<>(model, ReviewPrompts.SUMMARY_SYSTEM, prompt,
                TitleSummary.class, ReviewPrompts.summarySchema(), 2000L));
        if (s == null || s.oneLiner() == null || s.oneLiner().isBlank()) {
            throw new LlmException("한줄평이 비어 있음");
        }
        return new Generated(s, model);
    }

    public String currentModel() {
        boolean useClaude = llm.summaryProvider() == SummaryProvider.CLAUDE
                || (llm.summaryProvider() == SummaryProvider.AUTO && claude.available());
        return useClaude ? llm.summaryClaudeModel() : llm.summaryOllamaModel();
    }
}
