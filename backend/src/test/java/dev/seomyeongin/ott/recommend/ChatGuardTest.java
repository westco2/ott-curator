package dev.seomyeongin.ott.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.seomyeongin.ott.review.LlmRequest;
import dev.seomyeongin.ott.review.OllamaLlm;

/** 채팅 추천 지키기: 추천과 관계없는 말은 검색 없이 정해진 답, 한 사람이 연달아 보내지 못하게 */
class ChatGuardTest {

    static class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void 한_사람당_동시에_한_건_1분에_다섯_건() {
        MovableClock clock = new MovableClock();
        ChatLimiter limiter = new ChatLimiter(clock);

        assertThat(limiter.acquire(1)).isEmpty();
        assertThat(limiter.acquire(1)).hasValueSatisfying(m -> assertThat(m).contains("앞의 요청"));
        assertThat(limiter.acquire(2)).isEmpty();          // 다른 사람은 따로
        limiter.release(1);
        limiter.release(2);

        for (int i = 0; i < ChatLimiter.PER_WINDOW - 1; i++) {
            clock.now = clock.now.plusSeconds(5);
            assertThat(limiter.acquire(1)).isEmpty();
            limiter.release(1);
        }
        clock.now = clock.now.plusSeconds(5);                // 첫 요청에서 25초 뒤
        assertThat(limiter.acquire(1)).hasValueSatisfying(m -> assertThat(m).contains("35초 뒤"));

        clock.now = clock.now.plus(Duration.ofSeconds(36));  // 첫 요청이 1분 창에서 빠진다
        assertThat(limiter.acquire(1)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void 추천과_관계없는_말은_모델을_한_번만_부르고_정해진_답() {
        OllamaLlm llm = mock(OllamaLlm.class);
        when(llm.generate(any(LlmRequest.class))).thenReturn(
                new RecommendCriteria("OTHER", "TV", null, null, null, null, 0, 0, null, null, "사용자가 날씨를 물어보았습니다"));
        RecommendService service = new RecommendService(null, null, llm, null, "m") {
            @Override
            RecommendPrompts.Dictionary dictionary() {
                return new RecommendPrompts.Dictionary(List.of(), List.of(), List.of());
            }
        };

        RecommendService.Answer a = service.chat(List.of(new RecommendService.Message("user", "오늘 날씨 어때?")), List.of(), 1);

        assertThat(a.reply()).isEqualTo(RecommendService.OFF_TOPIC_REPLY);
        assertThat(a.items()).isEmpty();
        assertThat(a.criteria().summary()).isEmpty();        // "찾은 조건"을 띄우지 않는다
        verify(llm, times(1)).generate(any(LlmRequest.class));
    }

    @Test
    void 모르는_intent는_추천으로() {
        assertThat(new RecommendCriteria(null, null, null, null, null, null, 0, 0, null, null, "").offTopic()).isFalse();
    }
}
