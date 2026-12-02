package dev.seomyeongin.ott.source.netflix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

class NetflixTop10ClientTest {

    static final String HEADER = "country_name\tcountry_iso2\tweek\tcategory\tweekly_rank\tshow_title\tseason_title\tcumulative_weeks_in_top_10\n";

    @Test
    void 해당_국가의_최근_주만_남긴다() throws IOException {
        String tsv = HEADER
                + "Argentina\tAR\t2026-11-29\tFilms\t1\tPacífico\tN/A\t1\n"
                + "South Korea\tKR\t2026-11-29\tTV\t1\tThe Blue Road\tThe Blue Road: Limited Series\t2\n"
                + "South Korea\tKR\t2026-11-29\tFilms\t9\tDirty Money\tN/A\t8\n"
                + "South Korea\tKR\t2026-11-22\tTV\t1\tGood Partner\tGood Partner: Season 2\t1\n"
                + "South Korea\tKR\t2026-11-15\tTV\t1\tOld Show\tN/A\t3\n";

        List<NetflixTop10Client.Entry> entries = NetflixTop10Client.parse(new BufferedReader(new StringReader(tsv)), "KR", 2);

        assertThat(entries).extracting(NetflixTop10Client.Entry::showTitle)
                .containsExactly("The Blue Road", "Dirty Money", "Good Partner");
        assertThat(entries.getFirst()).isEqualTo(new NetflixTop10Client.Entry(LocalDate.of(2026, 11, 29), "TV", 1,
                "The Blue Road", "The Blue Road: Limited Series", 2));
        assertThat(entries.get(1).category()).isEqualTo("FILMS");
        assertThat(entries.get(1).seasonTitle()).isNull();
    }

    @Test
    void 파일_형식이_바뀌면_실패한다() {
        assertThatThrownBy(() -> NetflixTop10Client.parse(new BufferedReader(new StringReader("a\tb\n")), "KR", 2))
                .hasMessageContaining("형식");
    }
}
