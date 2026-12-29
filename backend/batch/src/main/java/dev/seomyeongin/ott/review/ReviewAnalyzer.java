package dev.seomyeongin.ott.review;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.config.OttProperties;

/**
 * 리뷰 분석 (설계 5-0 · 5-2). 로컬 모델(Gemma)이 리뷰 여러 개를 한 번에 분류하고,
 * 확신도가 낮은 리뷰만 다른 모델(기본 로컬 Qwen, 설정으로 Claude)이 묶어서 다시 판정한다.
 * 다른 계열 모델에게 맡겨야 같은 실수를 되풀이하지 않는다.
 */
@Service
public class ReviewAnalyzer {

    public record ReviewInput(long reviewId, String titleName, String typeLabel, String text) {
    }

    private final OllamaLlm local;
    private final ClaudeLlm claude;
    private final OttProperties.Llm llm;
    private final int maxChars;

    public ReviewAnalyzer(OllamaLlm local, ClaudeLlm claude, OttProperties props) {
        this.local = local;
        this.claude = claude;
        this.llm = props.llm();
        this.maxChars = props.review().maxChars();
    }

    public String localModel() {
        return llm.reviewModel();
    }

    public String escalationModel() {
        return llm.escalationModel();
    }

    /** 재판정 대상인가: Step 0 결과에 따라 MIXED 여부가 아니라 확신도만 본다 */
    public boolean needsEscalation(ReviewVerdict v) {
        return escalationOn() && v.confidence() < llm.escalationThreshold();
    }

    /**
     * 재판정 결과 대신 로컬 결과를 그대로 둘 경우: 로컬은 긍정, 재판정은 혼합.
     * 직접 정답을 붙여 본 표본(2026-12-04)에서 재판정 모델(Qwen)이 가벼운 단점이 붙은 호평을 혼합으로 깎았고,
     * 이 경우는 로컬(Gemma)이 14건 중 11건 맞았다. 다른 불일치는 대부분 재판정 모델이 맞았다.
     */
    public static boolean keepLocal(ReviewVerdict.Sentiment local, ReviewVerdict.Sentiment remote) {
        return local == ReviewVerdict.Sentiment.POSITIVE && remote == ReviewVerdict.Sentiment.MIXED;
    }

    /** 재판정을 켜 두었는가 (ott.llm.escalation) */
    public boolean escalationOn() {
        return llm.escalation() != OttProperties.Llm.Escalation.NONE;
    }

    /** 지금 재판정 모델을 쓸 수 없는 이유. 쓸 수 있으면 비어 있다 */
    public Optional<String> escalationProblem() {
        return switch (llm.escalation()) {
            case OLLAMA -> local.problem(llm.escalationModel());
            case CLAUDE -> claude.available() ? Optional.empty() : Optional.of("ANTHROPIC_API_KEY 없음");
            case NONE -> Optional.of("재판정을 꺼 둠 (ott.llm.escalation=none)");
        };
    }

    /** 결과는 입력 순서대로. 모델이 빠뜨리거나 번호를 틀리면 예외 (배치가 그 묶음을 건너뜀) */
    public List<ReviewVerdict> classify(List<ReviewInput> reviews) {
        ReviewVerdict.Batch batch = local.generate(request(llm.reviewModel(), reviews, 400L + 350L * reviews.size()));
        return inOrder(reviews, batch);
    }

    /** 확신도 낮은 리뷰들을 재판정 모델에 한 번에 보낸다. 결과는 입력 순서대로. */
    public List<ReviewVerdict> rejudge(List<ReviewInput> reviews) {
        StructuredLlm client = llm.escalation() == OttProperties.Llm.Escalation.CLAUDE ? claude : local;
        long maxTokens = Math.max(2000L, 400L + 350L * reviews.size());
        return inOrder(reviews, client.generate(request(llm.escalationModel(), reviews, maxTokens)));
    }

    private LlmRequest<ReviewVerdict.Batch> request(String model, List<ReviewInput> reviews, long maxTokens) {
        StringBuilder user = new StringBuilder();
        for (int i = 0; i < reviews.size(); i++) {
            ReviewInput r = reviews.get(i);
            user.append("[리뷰 ").append(i + 1).append("] 작품: ").append(r.titleName())
                    .append(" (").append(r.typeLabel()).append(")\n")
                    .append(clip(r.text())).append("\n\n");
        }
        return new LlmRequest<>(model, ReviewPrompts.REVIEW_SYSTEM, user.toString().strip(), ReviewVerdict.Batch.class,
                ReviewPrompts.reviewBatchSchema(), maxTokens);
    }

    /** 아주 긴 리뷰만 앞뒤를 남기고 자른다 (결론이 끝에 오는 경우가 많아 뒤도 남김) */
    String clip(String text) {
        if (text.length() <= maxChars) {
            return text;
        }
        int head = maxChars * 2 / 3;
        int tail = maxChars - head;
        return text.substring(0, head) + "\n…(중략)…\n" + text.substring(text.length() - tail);
    }

    private static List<ReviewVerdict> inOrder(List<ReviewInput> reviews, ReviewVerdict.Batch batch) {
        if (batch == null || batch.results() == null) {
            throw new LlmException("분석 결과가 비어 있음");
        }
        Map<Integer, ReviewVerdict> byIndex = new HashMap<>();
        for (ReviewVerdict v : batch.results()) {
            byIndex.putIfAbsent(v.index(), v);
        }
        List<ReviewVerdict> ordered = new ArrayList<>(reviews.size());
        for (int i = 1; i <= reviews.size(); i++) {
            ReviewVerdict v = byIndex.get(i);
            if (v == null || v.sentiment() == null) {
                throw new LlmException("리뷰 " + i + "번 결과가 없음 (받은 번호: " + byIndex.keySet() + ")");
            }
            ordered.add(normalize(v));
        }
        return ordered;
    }

    /**
     * 범위를 벗어난 값 · 누락된 목록을 정리한다.
     * Qwen은 스무 문장에 하나꼴로 한자 낱말을 섞는다("1차대전题材에 대한 몰입 부족"). 한줄평의 재료가 되므로 그 문장은 버린다.
     */
    private static ReviewVerdict normalize(ReviewVerdict v) {
        return new ReviewVerdict(v.index(), v.sentiment(),
                clamp(v.score(), -1, 1), clamp(v.confidence(), 0, 1),
                v.ambiguityReason() == null ? ReviewVerdict.AmbiguityReason.NONE : v.ambiguityReason(),
                v.aspects() == null ? List.of() : v.aspects().stream()
                        .filter(a -> a.aspect() != null)
                        .map(a -> new ReviewVerdict.AspectOpinion(a.aspect(), Integer.signum(a.polarity())))
                        .toList(),
                v.highlights() == null ? List.of() : v.highlights().stream()
                        .filter(h -> h != null && !h.isBlank() && h.codePoints().noneMatch(Character::isIdeographic))
                        .map(String::strip).limit(2).toList(),
                v.spoiler());
    }

    private static double clamp(double v, double min, double max) {
        return Double.isNaN(v) ? 0 : Math.max(min, Math.min(max, v));
    }
}
