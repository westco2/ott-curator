package dev.seomyeongin.ott.source.wikidata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class WikidataAwardsClientTest {

    static String binding(String kind, String qid, String awardEn, String awardKo, String parentEn, String time,
            String ctime) {
        StringBuilder sb = new StringBuilder("{\"imdb\":{\"value\":\"tt6751668\"},\"kind\":{\"value\":\"" + kind + "\"}");
        sb.append(",\"award\":{\"value\":\"http://www.wikidata.org/entity/").append(qid).append("\"}");
        if (awardEn != null) sb.append(",\"awardEn\":{\"value\":\"").append(awardEn).append("\"}");
        if (awardKo != null) sb.append(",\"awardKo\":{\"value\":\"").append(awardKo).append("\"}");
        if (parentEn != null) sb.append(",\"parentEn\":{\"value\":\"").append(parentEn).append("\"}");
        if (time != null) sb.append(",\"time\":{\"value\":\"").append(time).append("\"}");
        if (ctime != null) sb.append(",\"ctime\":{\"value\":\"").append(ctime).append("\"}");
        return sb.append('}').toString();
    }

    @Test
    void 시상식_연도를_쓰고_중복을_합친다() {
        String body = "{\"results\":{\"bindings\":["
                + binding("WON", "Q102427", "Academy Award for Best Picture", "아카데미 작품상", null, "2019-01-01T00:00:00Z", "2020-02-09T00:00:00Z") + ","
                + binding("WON", "Q102427", "Academy Award for Best Picture", "아카데미 작품상", "Academy Awards", "2019-01-01T00:00:00Z", "2020-02-09T00:00:00Z") + ","
                + binding("WON", "Q1524205", "Gilde Film Price", null, null, "2019-01-01T00:00:00Z", null)
                + "]}}";

        List<WikidataAwardsClient.Award> awards = new WikidataAwardsClient("http://unused").parse(body);

        assertThat(awards).containsExactly(
                new WikidataAwardsClient.Award("tt6751668", "Q102427", "WON", 2020, "Academy Award for Best Picture",
                        "아카데미 작품상", "아카데미상"),
                new WikidataAwardsClient.Award("tt6751668", "Q1524205", "WON", 2019, "Gilde Film Price", null, null));
    }
}
