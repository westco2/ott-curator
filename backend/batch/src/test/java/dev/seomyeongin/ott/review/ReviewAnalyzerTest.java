package dev.seomyeongin.ott.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.Llm.Escalation;
import dev.seomyeongin.ott.config.OttProperties.Llm.SummaryProvider;
import dev.seomyeongin.ott.review.ReviewAnalyzer.ReviewInput;
import dev.seomyeongin.ott.review.ReviewVerdict.AmbiguityReason;
import dev.seomyeongin.ott.review.ReviewVerdict.Aspect;
import dev.seomyeongin.ott.review.ReviewVerdict.AspectOpinion;
import dev.seomyeongin.ott.review.ReviewVerdict.Sentiment;

class ReviewAnalyzerTest {

    final OllamaLlm local = mock(OllamaLlm.class);
    final ClaudeLlm claude = mock(ClaudeLlm.class);

    static OttProperties props(Escalation escalation, int maxChars) {
        return new OttProperties(false, null, null, new OttProperties.Imdb(false, null, null, Path.of("."), null), null,
                new OttProperties.Llm("http://localhost:11434", Duration.ofMinutes(1), "", "gemma4:26b",
                        escalation == Escalation.CLAUDE ? "claude-haiku-5-5" : "qwen4:35b-a3b", escalation, 0.7, SummaryProvider.AUTO, "claude-sonnet-5-5", "gemma4:31b"),
                new OttProperties.Review(20, 100, maxChars, 5, 10, 200));
    }

    static ReviewVerdict verdict(int index, Sentiment s, double confidence) {
        return new ReviewVerdict(index, s, s == Sentiment.POSITIVE ? 0.8 : -0.6, confidence, AmbiguityReason.NONE,
                List.of(new AspectOpinion(Aspect.ACTING, 1)), List.of("연기가 좋음"), false);
    }

    static ReviewInput input(long id, String text) {
        return new ReviewInput(id, "기생충", "영화", text);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 번호가_섞여_와도_입력_순서대로_돌려주고_프롬프트에_번호와_작품을_넣는다() {
        given(local.generate(any())).willReturn(new ReviewVerdict.Batch(List.of(
                verdict(2, Sentiment.NEGATIVE, 0.9), verdict(1, Sentiment.POSITIVE, 0.95))));
        ReviewAnalyzer analyzer = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 4000));

        List<ReviewVerdict> result = analyzer.classify(List.of(input(10, "Great"), input(11, "Bad")));

        assertThat(result).extracting(ReviewVerdict::sentiment).containsExactly(Sentiment.POSITIVE, Sentiment.NEGATIVE);
        ArgumentCaptor<LlmRequest<ReviewVerdict.Batch>> captor = ArgumentCaptor.forClass(LlmRequest.class);
        Mockito.verify(local).generate(captor.capture());
        assertThat(captor.getValue().user()).contains("[리뷰 1] 작품: 기생충 (영화)\nGreat", "[리뷰 2]");
        assertThat(captor.getValue().model()).isEqualTo("gemma4:26b");
    }

    @Test
    void 결과가_빠지면_예외() {
        given(local.generate(any())).willReturn(new ReviewVerdict.Batch(List.of(verdict(1, Sentiment.POSITIVE, 0.9))));
        ReviewAnalyzer analyzer = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 4000));

        assertThatThrownBy(() -> analyzer.classify(List.of(input(1, "a"), input(2, "b"))))
                .isInstanceOf(LlmException.class).hasMessageContaining("2번");
    }

    @Test
    void 범위를_벗어난_값과_빈_항목을_정리한다() {
        given(local.generate(any())).willReturn(new ReviewVerdict.Batch(List.of(new ReviewVerdict(1, Sentiment.MIXED,
                3.0, -0.2, null, List.of(new AspectOpinion(Aspect.ENDING, -5), new AspectOpinion(null, 1)),
                List.of("1차대전题材에 대한 몰입 부족", " 결말이 아쉬움 ", "", "b", "c"), true))));
        ReviewAnalyzer analyzer = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 4000));

        ReviewVerdict v = analyzer.classify(List.of(input(1, "x"))).getFirst();

        assertThat(v.score()).isEqualTo(1.0);
        assertThat(v.confidence()).isZero();
        assertThat(v.ambiguityReason()).isEqualTo(AmbiguityReason.NONE);
        assertThat(v.aspects()).containsExactly(new AspectOpinion(Aspect.ENDING, -1));
        assertThat(v.highlights()).containsExactly("결말이 아쉬움", "b");
    }

    @Test
    void 확신도만으로_재판정_대상을_고르고_설정으로_끌_수_있다() {
        given(claude.available()).willReturn(true);
        ReviewAnalyzer on = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 4000));
        ReviewAnalyzer off = new ReviewAnalyzer(local, claude, props(Escalation.NONE, 4000));

        assertThat(on.needsEscalation(verdict(1, Sentiment.MIXED, 0.95))).isFalse();   // MIXED라도 확신 높으면 그대로
        assertThat(on.needsEscalation(verdict(1, Sentiment.POSITIVE, 0.5))).isTrue();
        assertThat(on.escalationProblem()).isEmpty();
        assertThat(off.needsEscalation(verdict(1, Sentiment.POSITIVE, 0.5))).isFalse();
        assertThat(off.escalationProblem()).isPresent();
    }

    @Test
    @SuppressWarnings("unchecked")
    void 재판정은_설정에_따라_로컬_Qwen이나_Claude에_묶어서_보낸다() {
        ReviewVerdict.Batch two = new ReviewVerdict.Batch(List.of(verdict(1, Sentiment.MIXED, 0.9),
                verdict(2, Sentiment.NEGATIVE, 0.9)));
        given(local.generate(any())).willReturn(two);
        given(claude.generate(any())).willReturn(two);
        List<ReviewInput> unsure = List.of(input(1, "a"), input(2, "b"));

        ReviewAnalyzer viaOllama = new ReviewAnalyzer(local, claude, props(Escalation.OLLAMA, 4000));
        assertThat(viaOllama.escalationProblem()).isEmpty();   // 로컬이라 키가 필요 없다
        assertThat(viaOllama.rejudge(unsure)).extracting(ReviewVerdict::sentiment)
                .containsExactly(Sentiment.MIXED, Sentiment.NEGATIVE);
        ArgumentCaptor<LlmRequest<ReviewVerdict.Batch>> captor = ArgumentCaptor.forClass(LlmRequest.class);
        Mockito.verify(local).generate(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo("qwen4:35b-a3b");
        assertThat(captor.getValue().user()).contains("[리뷰 1]", "[리뷰 2]");
        Mockito.verifyNoInteractions(claude);
        given(local.problem("qwen4:35b-a3b")).willReturn(Optional.of("모델 없음"));   // 받아 두지 않은 모델
        assertThat(viaOllama.escalationProblem()).hasValue("모델 없음");

        ReviewAnalyzer viaClaude = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 4000));
        given(claude.available()).willReturn(false);
        assertThat(viaClaude.escalationProblem()).hasValue("ANTHROPIC_API_KEY 없음");  // 키가 없으면 PENDING으로 미룸
        viaClaude.rejudge(unsure);
        Mockito.verify(claude).generate(any());
    }

    @Test
    void 재판정이_긍정을_혼합으로만_바꿀_때는_로컬_판정을_둔다() {
        assertThat(ReviewAnalyzer.keepLocal(Sentiment.POSITIVE, Sentiment.MIXED)).isTrue();
        assertThat(ReviewAnalyzer.keepLocal(Sentiment.POSITIVE, Sentiment.NEGATIVE)).isFalse();
        assertThat(ReviewAnalyzer.keepLocal(Sentiment.MIXED, Sentiment.POSITIVE)).isFalse();
        assertThat(ReviewAnalyzer.keepLocal(Sentiment.NEGATIVE, Sentiment.MIXED)).isFalse();
        assertThat(ReviewAnalyzer.keepLocal(Sentiment.POSITIVE, Sentiment.NONE)).isFalse();
    }

    @Test
    void 아주_긴_리뷰는_앞뒤를_남기고_자른다() {
        ReviewAnalyzer analyzer = new ReviewAnalyzer(local, claude, props(Escalation.CLAUDE, 30));
        String text = "A".repeat(50) + "END";

        String clipped = analyzer.clip(text);

        assertThat(clipped).startsWith("A".repeat(20)).endsWith("END").contains("(중략)");
        assertThat(analyzer.clip("short")).isEqualTo("short");
    }
}
