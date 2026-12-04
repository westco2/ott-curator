package dev.seomyeongin.ott.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TitleNormalizerTest {

    @Test
    void 공백_기호_대소문자를_없애고_괄호_부제를_뗀다() {
        assertThat(TitleNormalizer.normalize("오징어 게임")).isEqualTo("오징어게임");
        assertThat(TitleNormalizer.normalize("Mission: Impossible – Dead Reckoning")).isEqualTo("missionimpossibledeadreckoning");
        assertThat(TitleNormalizer.normalize("기생충 (흑백판)")).isEqualTo("기생충");
        assertThat(TitleNormalizer.normalize("ＡＢＣ　１２３")).isEqualTo("abc123");   // 전각 → 반각
    }

    @Test
    void 괄호가_제목의_일부면_남긴다() {
        assertThat(TitleNormalizer.normalize("(500)")).isEqualTo("500");
        assertThat(TitleNormalizer.normalize("(500) Days of Summer")).isEqualTo("daysofsummer");
        assertThat(TitleNormalizer.normalize("   ")).isNull();
        assertThat(TitleNormalizer.normalize(null)).isNull();
    }

    @Test
    void 초성을_뽑고_영문_숫자는_그대로_둔다() {
        assertThat(TitleNormalizer.choseong("기생충")).isEqualTo("ㄱㅅㅊ");
        assertThat(TitleNormalizer.choseong("오징어 게임 2")).isEqualTo("ㅇㅈㅇㄱㅇ2");
        assertThat(TitleNormalizer.choseong("빵과 Butter")).isEqualTo("ㅃㄱbutter");
    }

    @Test
    void 바이그램_유사도() {
        assertThat(TitleNormalizer.similarity("기생충", "기생충")).isEqualTo(1.0);
        assertThat(TitleNormalizer.similarity("오징어게임", "오징어게임2")).isGreaterThan(0.85);
        assertThat(TitleNormalizer.similarity("기생충", "살인의추억")).isZero();
        assertThat(TitleNormalizer.similarity("a", "ab")).isZero();
    }
}
