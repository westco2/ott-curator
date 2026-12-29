package dev.seomyeongin.ott.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.normalize.TitleNormalizer;

/** 대화에서 뽑은 조건으로 후보를 고르는 SQL을 실제 Postgres에서 확인한다 (모델은 부르지 않는다). */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class RecommendCandidatesIntegrationTest {

    @Autowired
    RecommendService service;
    @Autowired
    JdbcTemplate jdbc;

    long sf1, sf2, sf3, drama, interstellar;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider, person, user_reaction, user_subscription cascade");
        jdbc.update("insert into genre (code, name_ko, sort) values ('SCIFI', 'SF', 1), ('DRAMA', '드라마', 2) on conflict do nothing");
        interstellar = title(1, "인터스텔라", "SCIFI", 2014);
        sf1 = title(2, "마션", "SCIFI", 2015);
        sf2 = title(3, "그래비티", "SCIFI", 2013);
        sf3 = title(4, "컨택트", "SCIFI", 2016);
        drama = title(5, "벌새", "DRAMA", 2019);
    }

    @Test
    void 장르를_말하면_그_장르만_고르고_비슷한_작품_자체는_뺀다() {
        assertThat(service.candidates(criteria(List.of("SCIFI"), List.of("인터스텔라")), List.of(), 1L))
                .containsExactlyInAnyOrder(sf1, sf2, sf3);
    }

    @Test
    void 관심없음_좋아요_표시한_작품과_이미_보여준_작품은_빠진다() {
        jdbc.update("insert into user_reaction (user_id, title_id, reaction) values (1, ?, 'DISLIKE'), (1, ?, 'LIKE')", sf1, sf2);
        assertThat(service.candidates(criteria(List.of("SCIFI"), List.of()), List.of(sf3), 1L))
                .containsExactly(interstellar);
    }

    @Test
    void 봤어요로_표시한_작품은_빠지고_다른_사람의_표시는_상관없다() {
        jdbc.update("insert into app_user (username, display_name) values ('other', '다른 사람') on conflict do nothing");
        long other = jdbc.queryForObject("select id from app_user where username = 'other'", Long.class);
        jdbc.update("insert into user_watched (user_id, title_id) values (1, ?), (?, ?)", sf1, other, sf2);
        assertThat(service.candidates(criteria(List.of("SCIFI"), List.of()), List.of(), 1L))
                .containsExactlyInAnyOrder(interstellar, sf2, sf3);
    }

    @Test
    void OTT를_말하지_않으면_구독_OTT_안에서만_대여는_빼고() {
        jdbc.update("insert into provider (id, name, display_priority, enabled) values (8, 'Netflix', 1, true)");
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE'), (?, 8, 'RENT')", sf2, sf3);
        jdbc.update("insert into user_subscription (user_id, provider_id) values (1, 8)");
        assertThat(service.candidates(criteria(List.of("SCIFI"), List.of()), List.of(), 1L)).containsExactly(sf2);
    }

    @Test
    void 연도_범위() {
        RecommendCriteria c = new RecommendCriteria("RECOMMEND", "MOVIE", List.of(), List.of(), List.of(), List.of(), 2016, 0,
                List.of(), List.of(), "");
        assertThat(service.candidates(c, List.of(), 1L)).containsExactlyInAnyOrder(sf3, drama);
    }

    private static RecommendCriteria criteria(List<String> genres, List<String> similar) {
        return new RecommendCriteria("RECOMMEND", "ANY", genres, List.of(), List.of(), List.of(), 0, 0, similar, List.of(), "");
    }

    private long title(int tmdbId, String name, String genre, int year) {
        long id = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, release_date, tmdb_popularity, poster_path,
                                   detail_fetched_at, norm_title, norm_original, choseong)
                values ('MOVIE', ?, ?, ?, make_date(?, 6, 1), 10, '/p.jpg', now(), ?, ?, ?) returning id
                """, Long.class, tmdbId, name, name, year, TitleNormalizer.normalize(name), TitleNormalizer.normalize(name),
                TitleNormalizer.choseong(name));
        jdbc.update("insert into title_genre (title_id, genre_code) values (?, ?)", id, genre);
        jdbc.update("insert into rating_raw (title_id, source, score, vote_count) values (?, 'TMDB', 7.5, 1000)", id);
        return id;
    }
}
