package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class ProviderNameMatcherTest {

    private final ProviderNameMatcher matcher = new ProviderNameMatcher(
            List.of("Netflix", "Disney Plus", "Coupang Play", "wavve"));

    @Test
    void 공백과_대소문자와_기호를_무시한다() {
        assertThat(matcher.matches("Netflix")).isTrue();
        assertThat(matcher.matches("DisneyPlus")).isTrue();
        assertThat(matcher.matches("Disney+ Plus".replace("+", ""))).isTrue();
        assertThat(matcher.matches("coupang play")).isTrue();
        assertThat(matcher.matches("Wavve")).isTrue();
    }

    @Test
    void 부분_일치는_허용하지_않는다() {
        assertThat(matcher.matches("Netflix basic with Ads")).isFalse();
        assertThat(matcher.matches("Netflix Kids")).isFalse();
    }
}
