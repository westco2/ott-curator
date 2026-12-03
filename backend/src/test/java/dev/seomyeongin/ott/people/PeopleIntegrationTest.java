package dev.seomyeongin.ott.people;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbApiException;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import tools.jackson.databind.json.JsonMapper;

/** 전체 크레딧 · 사람 화면: TMDB는 가짜, 카탈로그 연결과 캐시 · 오류 응답은 실제로 */
@SpringBootTest(properties = "ott.admin.password=test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PeopleIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    TmdbClient tmdb;

    long squid;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, person cascade");
        squid = title("TV", 93405, "오징어 게임", 100);
        title("MOVIE", 496243, "기생충", 80);
        jdbc.update("insert into person (id, name) values (1, '황동혁')");
        jdbc.update("insert into title_credit (title_id, person_id, role, ord) values (?, 1, 'CREATOR', 0)", squid);
    }

    @Test
    void 작품_전체_크레딧에_크리에이터를_앞에_붙이고_다시_열면_TMDB를_또_부르지_않는다() throws Exception {
        when(tmdb.credits(TitleType.TV, 93405)).thenReturn(JsonMapper.builder().build().readTree("""
                {"crew": [{"id": 1, "name": "황동혁", "jobs": [{"job": "Director"}], "total_episode_count": 9}],
                 "cast": [{"id": 10, "name": "이정재", "roles": [{"character": "성기훈"}]}]}"""));
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/titles/" + squid + "/credits")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.crew.length()").value(1))
                    .andExpect(jsonPath("$.crew[0].role").value("크리에이터"))
                    .andExpect(jsonPath("$.cast[0].role").value("성기훈"));
        }
        verify(tmdb, times(1)).credits(TitleType.TV, 93405);
        mvc.perform(get("/api/titles/999999/credits")).andExpect(status().isNotFound());
    }

    @Test
    void 사람_화면은_카탈로그에_있는_작품만_인기순_카드로() throws Exception {
        when(tmdb.person(21)).thenReturn(JsonMapper.builder().build().readTree("""
                {"id": 21, "name": "이정재", "known_for_department": "Acting",
                 "combined_credits": {"cast": [
                   {"media_type": "movie", "id": 496243, "character": "카메오"},
                   {"media_type": "tv", "id": 93405, "character": "성기훈"},
                   {"media_type": "movie", "id": 1, "character": "카탈로그에 없는 영화"}]}}"""));
        mvc.perform(get("/api/people/21")).andExpect(status().isOk())
                .andExpect(jsonPath("$.knownFor").value("배우"))
                .andExpect(jsonPath("$.totalWorks").value(3))
                .andExpect(jsonPath("$.titles.length()").value(2))
                .andExpect(jsonPath("$.titles[0].title.titleKo").value("오징어 게임"))
                .andExpect(jsonPath("$.titles[0].role").value("성기훈"));
    }

    @Test
    void TMDB에_없는_사람은_404_연결_실패는_502() throws Exception {
        when(tmdb.person(404)).thenThrow(new TmdbApiException(404, "없음"));
        when(tmdb.person(500)).thenThrow(new TmdbApiException("연결 실패", new RuntimeException()));
        mvc.perform(get("/api/people/404")).andExpect(status().isNotFound());
        mvc.perform(get("/api/people/500")).andExpect(status().isBadGateway());
    }

    private long title(String type, int tmdbId, String name, double popularity) {
        return jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, poster_path, tmdb_popularity, detail_fetched_at)
                values (?, ?, ?, '/p.jpg', ?, now()) returning id""", Long.class, type, tmdbId, name, popularity);
    }
}
