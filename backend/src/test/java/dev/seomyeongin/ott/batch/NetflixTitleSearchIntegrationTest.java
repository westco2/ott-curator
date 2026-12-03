package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.batch.NetflixTitleMatcher.Miss;
import dev.seomyeongin.ott.batch.NetflixTitleMatcher.Result;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 넷플릭스 TOP 10 영어 제목 → 작품: 제목이 정확히 같은 작품만, 여럿이면 순위에 오른 때와 가까운 작품 */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class NetflixTitleSearchIntegrationTest {

    static final LocalDate WEEK = LocalDate.of(2026, 11, 22);
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    NetflixTitleMatcher matcher;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    TmdbClient tmdb;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider cascade");
        jdbc.update("insert into provider (id, name, display_priority, enabled) values (8, 'Netflix', 1, true), (97, 'Watcha', 2, true)");
        netflix(572195, "더러운 돈에 손대지 마라");
        netflix(458638, "더티 머니 (1995)");
        netflix(9001, "힐즈 아이즈");
        netflix(9002, "목");
        long other = jdbc.queryForObject("insert into title (type, tmdb_id, title_ko) values ('MOVIE', 9003, '왓챠에만') returning id", Long.class);
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 97, 'FLATRATE')", other);
        when(tmdb.alternativeTitles(eq(TitleType.MOVIE), anyInt())).thenReturn(json("{\"titles\":[]}"));
    }

    private void netflix(int tmdbId, String name) {
        long id = jdbc.queryForObject("insert into title (type, tmdb_id, title_ko) values ('MOVIE', ?, ?) returning id", Long.class, tmdbId, name);
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", id);
    }

    private static JsonNode json(String s) {
        return JSON.readTree(s);
    }

    private static JsonNode page(int page, int total, String... results) {
        return json("{\"page\":" + page + ",\"total_pages\":" + total + ",\"results\":[" + String.join(",", results) + "]}");
    }

    private static String movie(int id, String title, String original, String date) {
        return "{\"id\":" + id + ",\"title\":\"" + title + "\",\"original_title\":\"" + original + "\",\"release_date\":\"" + date + "\"}";
    }

    @Test
    void 제목이_일부만_겹치면_잇지_않는다() {
        when(tmdb.searchEnglish(TitleType.MOVIE, "The Eyes", 1))
                .thenReturn(page(1, 1, movie(9001, "The Hills Have Eyes", "The Hills Have Eyes", "2006-03-10")));
        assertThat(matcher.match("FILMS", "The Eyes", WEEK)).isEqualTo(new Result(null, Miss.NOT_ON_TMDB));
    }

    @Test
    void 같은_제목이_여럿이면_순위에_오른_때와_가까운_작품_다음_페이지까지() {
        when(tmdb.searchEnglish(TitleType.MOVIE, "Dirty Money", 1))
                .thenReturn(page(1, 2, movie(458638, "Dirty Money", "Dirty Money", "1995-05-12"), movie(1, "Dirty Money Heist", "x", "")));
        when(tmdb.searchEnglish(TitleType.MOVIE, "Dirty Money", 2))
                .thenReturn(page(2, 2, movie(572195, "Dirty Money", "더러운 돈에 손대지 마라", "2024-10-17")));
        assertThat(matcher.match("FILMS", "Dirty Money", WEEK).tmdbId()).isEqualTo(572195);
    }

    @Test
    void 나라별_다른_제목이_같아도_인정하고_문장부호는_무시한다() {
        when(tmdb.searchEnglish(TitleType.MOVIE, "Kubi", 1)).thenReturn(page(1, 1, movie(9002, "Head", "首", "2023-11-23")));
        when(tmdb.alternativeTitles(TitleType.MOVIE, 9002)).thenReturn(json("{\"titles\":[{\"iso_3166_1\":\"US\",\"title\":\"KUBI!\"}]}"));
        assertThat(matcher.match("FILMS", "Kubi", WEEK).tmdbId()).isEqualTo(9002);
    }

    @Test
    void TMDB엔_있지만_한국_넷플릭스_작품이_아니면_이유를_남긴다() {
        when(tmdb.searchEnglish(TitleType.MOVIE, "Only Watcha", 1)).thenReturn(page(1, 1, movie(9003, "Only Watcha", "Only Watcha", "2026-01-01")));
        assertThat(matcher.match("FILMS", "Only Watcha", WEEK)).isEqualTo(new Result(null, Miss.NOT_IN_CATALOG));
    }

    @Test
    void 정규화() {
        assertThat(NetflixTitleMatcher.sameTitle("myboss myhero".replace(" ", ""), "My Boss, My Hero")).isTrue();
        assertThat(NetflixTitleMatcher.sameTitle(null, "x")).isFalse();
    }
}
