package dev.seomyeongin.ott.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.normalize.TitleNormalizer;

/** 검색 · 홈 줄 · 상세 · 시즌 조회를 실제 Postgres(pg_trgm)에서 확인한다. */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class CatalogQueriesIntegrationTest {

    @Autowired
    TitleQueryRepository titles;
    @Autowired
    HomeRows home;
    @Autowired
    TitleDetailQuery details;
    @Autowired
    ShowcaseQuery showcase;
    @Autowired
    JdbcTemplate jdbc;

    long squidGame;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider, person, netflix_top10, netflix_title_map, title_award cascade");
        squidGame = title("TV", 1, "오징어 게임", "오징어 게임", "2021-09-17", 100);
        title("TV", 2, "오징어 게임: 더 챌린지", "Squid Game: The Challenge", "2023-11-22", 50);
        long parasite = title("MOVIE", 3, "기생충", "기생충", "2019-05-30", 80);   // 한국 작품은 원제도 한글이다
        jdbc.update("update title set title_en = 'Parasite', norm_en = 'parasite' where id = ?", parasite);
        jdbc.update("update title set title_en = 'Squid Game', norm_en = 'squidgame' where id = ?", squidGame);
        jdbc.update("insert into provider (id, name, logo_path, display_priority, enabled) values (8, 'Netflix', '/n.jpg', 1, true)");
        for (int i = 0; i < 6; i++) {
            long id = title("MOVIE", 100 + i, "새 영화 " + i, "New " + i,
                    java.time.LocalDate.now().minusDays(10 + i).toString(), 10 + i);
            jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", id);
        }
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", squidGame);
        jdbc.update("""
                insert into title_season (title_id, season_number, name, tmdb_score, imdb_score, imdb_votes, imdb_rated_episodes)
                values (?, 1, '시즌 1', 8.2, 8.07, 216148, 9), (?, 2, '시즌 2', 8.1, 7.54, 132335, 7),
                       (?, 0, '스페셜', null, null, null, null)
                """, squidGame, squidGame, squidGame);
    }

    @Test
    void 띄어쓰기_원제_영어_제목_초성으로_찾고_정확히_같은_제목이_먼저() {
        assertThat(names(titles.searchByTitle("오징어게임", 10))).containsExactly("오징어 게임", "오징어 게임: 더 챌린지");
        assertThat(names(titles.searchByTitle("Parasite", 10))).containsExactly("기생충");
        assertThat(names(titles.searchByTitle("squid game", 10))).containsExactly("오징어 게임", "오징어 게임: 더 챌린지");
        assertThat(titles.searchByTitle("squid game", 1).getFirst().titleEn()).isEqualTo("Squid Game");   // 검색 화면이 차례를 정하는 데 쓴다
        assertThat(names(titles.searchByTitle("parasit", 10))).containsExactly("기생충");
        assertThat(names(titles.searchByTitle("New 3", 10))).first().isEqualTo("새 영화 3");
        assertThat(names(titles.searchByTitle("ㄱㅅㅊ", 10))).containsExactly("기생충");
        assertThat(names(titles.searchByTitle("ㅇㅈㅇ", 10))).hasSize(2);
        assertThat(titles.searchByTitle("!!!", 10)).isEmpty();
    }

    @Test
    void 따로_돈을_내는_대여와_구매는_OTT_로고와_필터에서_뺀다() {
        jdbc.update("insert into provider (id, name, logo_path, display_priority, enabled) values (356, 'wavve', '/w.jpg', 2, true)");
        jdbc.update("""
                insert into title_provider (title_id, provider_id, monetization)
                select id, 356, m from title, unnest(array['RENT', 'BUY']) m where tmdb_id in (1, 3)
                """);
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) select id, 356, 'FLATRATE' from title where tmdb_id = 2");

        assertThat(names(titles.search(null, 356, null, TitleQueryRepository.Sort.POPULAR, 0, 10).items()))
                .containsExactly("오징어 게임: 더 챌린지");
        assertThat(titles.searchByTitle("기생충", 1).getFirst().providerIds()).isEmpty();
        assertThat(titles.searchByTitle("오징어 게임", 1).getFirst().providerIds()).containsExactly(8);   // 넷플릭스는 구독으로
    }

    @Test
    void 홈은_넷플릭스_공식_TOP10과_새로_나온_영화_줄을_만든다() {
        java.time.LocalDate week = java.time.LocalDate.of(2026, 11, 29);
        List<Long> movies = jdbc.queryForList("select id from title where tmdb_id >= 100 order by tmdb_id", Long.class);
        for (int i = 0; i < movies.size(); i++) {
            String show = "New Movie " + i;
            jdbc.update("insert into netflix_top10 (week, category, rank, show_title) values (?, 'FILMS', ?, ?)",
                    week, movies.size() - i, show);     // 인기도와 반대 순서로 순위를 매긴다
            jdbc.update("insert into netflix_title_map (category, show_title, tmdb_id, title_id) values ('FILMS', ?, ?, ?)",
                    show, 100 + i, movies.get(i));
        }
        jdbc.update("insert into netflix_top10 (week, category, rank, show_title) values (?, 'FILMS', 7, 'Unknown')", week);
        jdbc.update("insert into netflix_top10 (week, category, rank, show_title) values (?, 'FILMS', 1, 'Old')",
                week.minusWeeks(1));

        home.evict();
        List<HomeRows.Row> rows = home.rows();

        HomeRows.Row top = rows.stream().filter(r -> r.key().equals("netflix-top10-films")).findFirst().orElseThrow();
        assertThat(top.kind()).isEqualTo(HomeRows.Kind.TOP10);
        assertThat(top.subtitle()).endsWith("11/23~11/29");
        assertThat(top.ranks()).containsExactly(1, 2, 3, 4, 5, 6);            // 공식 순위 순서 (인기도 무시)
        assertThat(top.missing()).containsExactly(new HomeRows.Missing(7, "Unknown", "정보 준비 중", "작품을 찾는 중이에요"));
        assertThat(names(top.items()).getFirst()).isEqualTo("새 영화 5");
        assertThat(rows).noneMatch(r -> r.key().equals("netflix-top10-tv"));  // 5편 미만

        HomeRows.Row fresh = rows.stream().filter(r -> r.key().equals("new-movies")).findFirst().orElseThrow();
        assertThat(names(fresh.items())).hasSize(6).doesNotContain("기생충");   // 공개일 기준 최근 90일
        assertThat(rows).noneMatch(r -> r.key().equals("hidden-gems"));       // 5편 미만인 줄은 뺀다
        assertThat(rows).noneMatch(r -> r.key().startsWith("netflix-top10-us")); // 미국 순위가 없으면 줄도 없다
    }

    @Test
    void 미국_TOP10은_한국에서_볼_수_있는_작품만_시즌을_합쳐_새로_나온_줄_뒤에() {
        java.time.LocalDate week = java.time.LocalDate.of(2026, 11, 29);
        List<Long> movies = jdbc.queryForList("select id from title where tmdb_id >= 100 order by tmdb_id", Long.class);
        for (int i = 0; i < movies.size(); i++) {
            jdbc.update("insert into netflix_title_map (category, show_title, tmdb_id, title_id) values ('FILMS', ?, ?, ?)",
                    "New Movie " + i, 100 + i, movies.get(i));
            jdbc.update("insert into netflix_top10 (country, week, category, rank, show_title) values ('KR', ?, 'FILMS', ?, ?)",
                    week, i + 1, "New Movie " + i);
        }
        // 미국: 1위는 한국에 없는 작품(연결 안 됨), 2~6위는 카탈로그 작품, 7위는 2위 작품의 다른 시즌(같은 제목)
        jdbc.update("insert into netflix_top10 (country, week, category, rank, show_title) values ('US', ?, 'FILMS', 1, 'US Only')", week);
        jdbc.update("insert into netflix_title_map (category, show_title, miss_reason) values ('FILMS', 'US Only', 'NOT_IN_CATALOG')");
        for (int i = 0; i < 5; i++) {
            jdbc.update("insert into netflix_top10 (country, week, category, rank, show_title) values ('US', ?, 'FILMS', ?, ?)",
                    week, i + 2, "New Movie " + (5 - i));
        }
        jdbc.update("insert into netflix_top10 (country, week, category, rank, show_title, season_title) values ('US', ?, 'FILMS', 7, 'New Movie 5', 'New Movie 5: Season 1')", week);
        jdbc.update("update netflix_top10 set season_title = 'New Movie 5: Season 2' where country = 'US' and rank = 2");

        home.evict();
        List<HomeRows.Row> rows = home.rows();
        List<String> keys = rows.stream().map(HomeRows.Row::key).toList();
        HomeRows.Row us = rows.stream().filter(r -> r.key().equals("netflix-top10-us-films")).findFirst().orElseThrow();
        assertThat(us.title()).isEqualTo("미국 넷플릭스 영화 TOP 10");
        assertThat(us.ranks()).containsExactly(2, 3, 4, 5, 6, 7);              // 1위(한국에 없음)는 빈 카드, 같은 작품의 다른 시즌도 제 순위에
        assertThat(us.seasons()).containsExactly("시즌 2", null, null, null, null, "시즌 1");
        assertThat(us.items().get(5).id()).isEqualTo(us.items().get(0).id());
        assertThat(us.missing()).containsExactly(new HomeRows.Missing(1, "US Only", "한국 미공개", "한국 넷플릭스에는 없는 작품이에요"));   // 빈 카드 자리
        assertThat(names(us.items()).getFirst()).isEqualTo("새 영화 5");
        assertThat(keys.indexOf("netflix-top10-films")).isLessThan(keys.indexOf("new-movies"));
        assertThat(keys.indexOf("new-movies")).isLessThan(keys.indexOf("netflix-top10-us-films"));
        HomeRows.Row kr = rows.stream().filter(r -> r.key().equals("netflix-top10-films")).findFirst().orElseThrow();
        assertThat(kr.ranks()).containsExactly(1, 2, 3, 4, 5, 6);              // 한국 줄은 미국 순위와 섞이지 않는다
        assertThat(showcase.featured(java.time.LocalDate.of(2026, 12, 3)))                // 대표 작품은 한국 1~2위만
                .filteredOn(f -> f.label() != null && f.label().startsWith("넷플릭스"))
                .extracting(f -> f.title().id()).doesNotContain(movies.get(5));
    }

    @Test
    void 모든_줄_조건이_실제로_돈다() {
        assertThat(HomeRows.allDefs()).allSatisfy(d -> {
            assertThat(d.where()).doesNotContain("and null", "or null", "(null").doesNotStartWith("null");   // 초기화 순서 실수로 끼어든 null
            titles.cards(HomeRows.BASE + " and " + d.where(), d.orderBy(), java.util.Map.of(), 1, 0);
        });
        assertThat(HomeRows.allDefs()).extracting(HomeRows.Def::key).doesNotHaveDuplicates();
    }

    @Test
    void 크리스마스_시즌에는_새로_나온_줄_아래에_크리스마스_줄() {
        jdbc.update("insert into tag (code, name_ko, category) values ('christmas', '크리스마스', 'OCCASION') on conflict (code) do nothing");
        jdbc.update("""
                insert into title_tag (title_id, tag_id, source, weight)
                select t.id, tag.id, 'LLM', 0.9 from title t, tag where tag.code = 'christmas' and t.tmdb_id >= 100
                """);
        HomeRows december = new HomeRows(titles, org.springframework.jdbc.core.simple.JdbcClient.create(jdbc),
                java.time.Clock.fixed(java.time.Instant.parse("2026-12-04T03:00:00Z"), java.time.ZoneId.of("Asia/Seoul")));
        HomeRows july = new HomeRows(titles, org.springframework.jdbc.core.simple.JdbcClient.create(jdbc),
                java.time.Clock.fixed(java.time.Instant.parse("2026-07-04T03:00:00Z"), java.time.ZoneId.of("Asia/Seoul")));

        List<String> keys = december.rows().stream().map(HomeRows.Row::key).toList();
        assertThat(keys).contains("christmas").doesNotContain("winter");            // 겨울 태그 작품이 없으면 줄도 없다
        assertThat(keys.indexOf("christmas")).isEqualTo(keys.indexOf("new-movies") + 1);
        assertThat(july.rows()).extracting(HomeRows.Row::key).doesNotContain("christmas");
    }

    @Test
    void 상세와_시즌() {
        TitleDetailQuery.TitleView view = details.find(squidGame, 1L).orElseThrow();
        assertThat(view.titleKo()).isEqualTo("오징어 게임");
        assertThat(view.providers()).extracting(TitleDetailQuery.ProviderOffer::name).containsExactly("Netflix");
        assertThat(view.reviews()).isNull();
        assertThat(view.awards()).isEmpty();

        assertThat(details.seasons(squidGame)).extracting(TitleDetailQuery.SeasonView::seasonNumber)
                .containsExactly(0, 1, 2);
        assertThat(details.seasons(squidGame).get(1).imdbScore()).isEqualTo(8.07);
        assertThat(details.find(999_999, 1L)).isEmpty();
    }

    @Test
    void 수상_내역은_주요_시상식_수상이_먼저이고_같은_상의_후보는_뺀다() {
        long parasite = jdbc.queryForObject("select id from title where tmdb_id = 3", Long.class);
        jdbc.update("""
                insert into title_award (title_id, award_qid, result, year, name_en, name_ko, ceremony) values
                (?, 'Q1', 'WON', 2019, 'Gilde Film Price', null, null),
                (?, 'Q102427', 'NOMINATED', 2020, 'Academy Award for Best Picture', '아카데미 작품상', '아카데미상'),
                (?, 'Q102427', 'WON', 2020, 'Academy Award for Best Picture', '아카데미 작품상', '아카데미상'),
                (?, 'Q277751', 'NOMINATED', 2020, 'Academy Award for Best Production Design', '아카데미 미술상', '아카데미상'),
                (?, 'Q179808', 'WON', 2019, 'Palme d''Or', '황금종려상', '칸 영화제')
                """, parasite, parasite, parasite, parasite, parasite);

        assertThat(details.find(parasite, 1L).orElseThrow().awards())
                .extracting(a -> a.result() + " " + (a.nameKo() != null ? a.nameKo() : a.nameEn()))
                .containsExactly("WON 아카데미 작품상", "NOMINATED 아카데미 미술상", "WON 황금종려상", "WON Gilde Film Price");
    }

    @Test
    void 비슷한_작품은_같은_종류에서_태그가_겹치는_순서() {
        long parasite = jdbc.queryForObject("select id from title where tmdb_id = 3", Long.class);
        List<Long> movies = jdbc.queryForList("select id from title where tmdb_id >= 100 order by tmdb_id", Long.class);
        jdbc.update("insert into tag (code, name_ko, category, active) values ('t1', '태그1', 'THEME', true), ('t2', '태그2', 'THEME', true) on conflict (code) do nothing");
        long t1 = jdbc.queryForObject("select id from tag where code = 't1'", Long.class);
        long t2 = jdbc.queryForObject("select id from tag where code = 't2'", Long.class);
        jdbc.update("insert into title_tag (title_id, tag_id, source) values (?, ?, 'T'), (?, ?, 'T'), (?, ?, 'T'), (?, ?, 'T'), (?, ?, 'T')",
                parasite, t1, parasite, t2, movies.get(0), t1, movies.get(1), t1, movies.get(1), t2);
        jdbc.update("insert into title_tag (title_id, tag_id, source) values (?, ?, 'T')", squidGame, t1);   // 드라마는 빠진다
        for (long id : List.of(movies.get(0), movies.get(1), squidGame)) {
            jdbc.update("insert into rating_raw (title_id, source, score, vote_count) values (?, 'TMDB', 7, 100)", id);
        }
        assertThat(showcase.similar(parasite, 10, 1L)).extracting(TitleCard::id).containsExactly(movies.get(1), movies.get(0));
    }

    @Test
    void OTT에_새로_들어온_작품은_첫_수집일을_빼고_최근_2주만() {
        List<Long> movies = jdbc.queryForList("select id from title where tmdb_id >= 100 order by tmdb_id", Long.class);
        // 첫 수집(20일 전)에 다 같이 들어온 것처럼 맞춘 뒤, 그 뒤에 새로 들어온 것 5편 · 3주 전 것 1편
        jdbc.update("update title_provider set first_seen_at = now() - interval '20 days'");
        for (int i = 0; i < 5; i++) {
            jdbc.update("update title_provider set first_seen_at = now() - (? || ' days')::interval where title_id = ?",
                    String.valueOf(i + 1), movies.get(i));
        }
        jdbc.update("update title_provider set first_seen_at = now() - interval '19 days' where title_id = ?", squidGame);

        home.evict();
        HomeRows.Row row = home.rows().stream().filter(r -> r.key().equals("new-on-ott")).findFirst().orElseThrow();
        assertThat(row.items()).extracting(TitleCard::id).containsExactlyElementsOf(movies.subList(0, 5));   // 최근 들어온 순

        jdbc.update("update title_provider set first_seen_at = now() - interval '1 days'");   // 첫 수집 직후: 전부 첫날
        home.evict();
        assertThat(home.rows()).noneMatch(r -> r.key().equals("new-on-ott"));
    }

    @Test
    void 시즌_이름() {
        assertThat(HomeRows.seasonLabel("The Hunting Wives: Season 2")).isEqualTo("시즌 2");
        assertThat(HomeRows.seasonLabel("Nine to Six: Season1")).isEqualTo("시즌 1");
        assertThat(HomeRows.seasonLabel("I am Solo: Part 34")).isEqualTo("파트 34");
        assertThat(HomeRows.seasonLabel("Dead-End Job: Limited Series")).isEqualTo("리미티드 시리즈");
        assertThat(HomeRows.seasonLabel("Raw: November 23, 2026")).isEqualTo("November 23, 2026");
        assertThat(HomeRows.seasonLabel("N/A")).isNull();
    }

    @Test
    void 날짜별로_고르되_순서와_상위는_유지한다() {
        List<Integer> items = java.util.stream.IntStream.range(0, 40).boxed().toList();
        List<Integer> a = HomeRows.dailyPick(items, 20, 1);
        List<Integer> b = HomeRows.dailyPick(items, 20, 2);
        assertThat(a).hasSize(20).isSorted().startsWith(0, 1, 2, 3, 4);
        assertThat(a).isNotEqualTo(b);
        assertThat(HomeRows.dailyPick(items, 20, 1)).isEqualTo(a);
    }

    @Test
    void 홈은_줄을_나눠서_보낸다() {
        home.evict();
        HomeRows.Page first = home.page(0, 1);
        assertThat(first.rows()).hasSize(1);
        assertThat(home.page(1, 50).hasMore()).isFalse();
    }

    private long title(String type, int tmdbId, String titleKo, String original, String released, double popularity) {
        return jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, release_date, tmdb_popularity, poster_path,
                                   detail_fetched_at, norm_title, norm_original, choseong)
                values (?, ?, ?, ?, ?::date, ?, '/p.jpg', now(), ?, ?, ?) returning id
                """, Long.class, type, tmdbId, titleKo, original, released, popularity,
                TitleNormalizer.normalize(titleKo), TitleNormalizer.normalize(original), TitleNormalizer.choseong(titleKo));
    }

    private static List<String> names(List<TitleCard> cards) {
        return cards.stream().map(TitleCard::titleKo).toList();
    }
}
