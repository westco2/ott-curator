package dev.seomyeongin.ott.source.wikidata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AwardCeremoniesTest {

    @Test
    void 주요_시상식만_가려낸다() {
        assertThat(AwardCeremonies.classify("Academy Award for Best Picture", "Academy Awards")).isEqualTo("아카데미상");
        assertThat(AwardCeremonies.classify("Palme d'Or", null)).isEqualTo("칸 영화제");
        assertThat(AwardCeremonies.classify("BAFTA Award for Best Film", "British Academy Film Awards"))
                .isEqualTo("영국 아카데미(BAFTA)");
        assertThat(AwardCeremonies.classify("Primetime Emmy Award for Outstanding Drama Series", null)).isEqualTo("에미상");
        assertThat(AwardCeremonies.classify("Baeksang Arts Award for Best Drama", null)).isEqualTo("백상예술대상");
        assertThat(AwardCeremonies.classify("Golden Globe Award for Best Director", "Golden Globes")).isEqualTo("골든글로브");
    }

    @Test
    void 비슷한_이름의_다른_상은_뺀다() {
        assertThat(AwardCeremonies.classify("International Submission to the Academy Awards", null)).isNull();
        assertThat(AwardCeremonies.classify("Japan Academy Film Prize for Picture of the Year", null)).isNull();
        assertThat(AwardCeremonies.classify("Critics' Choice Movie Award for Best Director", null)).isNull();
        assertThat(AwardCeremonies.classify(null, null)).isNull();
    }
}
