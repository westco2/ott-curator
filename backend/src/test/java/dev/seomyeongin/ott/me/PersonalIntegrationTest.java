package dev.seomyeongin.ott.me;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.api.TitleDetailQuery;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.auth.AppPrincipal;
import dev.seomyeongin.ott.auth.AppUserService;
import dev.seomyeongin.ott.embed.Embedder;
import dev.seomyeongin.ott.embed.Vectors;
import dev.seomyeongin.ott.normalize.TitleNormalizer;

/**
 * 취향 추천 · 뜻으로 찾기 · 보고 싶어요 / 봤어요 · 구독 OTT를 실제 Postgres(pgvector)에서 확인한다.
 * 임베딩은 모델 대신 손으로 만든 벡터를 넣는다: 축 0 = "SF", 축 1 = "로맨스", 축 2 = "공포".
 */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class PersonalIntegrationTest {

    @Autowired
    TasteRecommender taste;
    @Autowired
    SemanticSearch semantic;
    @Autowired
    QueryHints hints;
    @Autowired
    PersonalController controller;
    @Autowired
    TitleDetailQuery details;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AppUserService users;

    long sf1, sf2, sf3, sfNew, sfOld, sfClassic, romance1, romance2, horror1, horrorish;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider, person, user_reaction, user_watched, user_subscription cascade");
        jdbc.update("delete from app_user where id <> 1");
        loginAs(1);
        jdbc.update("insert into provider (id, name, logo_path, display_priority, enabled) values (8, 'Netflix', null, 1, true), (337, 'Disney Plus', null, 2, true)");
        sf1 = title(1, "인터스텔라", 2014, 1, 0.05, 0);
        sf2 = title(2, "마션", 2015, 1, 0.1, 0);
        sf3 = title(3, "그래비티", 2013, 1, 0, 0.05);
        sfNew = title(4, "새 우주 영화", 2025, 1, 0.08, 0.02);
        sfOld = title(5, "옛 우주 영화", 1995, 1, 0.12, 0);
        sfClassic = title(6, "SF 고전", 1980, 0.9, 0.3, 0);
        romance1 = title(7, "노트북", 2004, 0, 1, 0);
        romance2 = title(8, "어바웃 타임", 2013, 0.05, 1, 0);
        horror1 = title(9, "컨저링", 2013, 0, 0, 1);
        horrorish = title(10, "우주 공포", 2019, 0.75, 0, 0.66);
        for (long id : List.of(sf1, sf2, sf3, sfNew, sfOld, sfClassic, romance1, romance2, horror1, horrorish)) {
            jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", id);
        }
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 337, 'FLATRATE')", romance2);
    }

    @Test
    void 좋아요가_3편보다_적으면_처음_고르기부터() {
        like(sf1);
        like(sf2);
        TasteRecommender.Result r = taste.recommend(1, 10);
        assertThat(r.coldStart()).isTrue();
        assertThat(r.likeCount()).isEqualTo(2);
        assertThat(taste.starter(1, 10)).extracting(TitleCard::id).doesNotContain(sf1, sf2).isNotEmpty();
    }

    @Test
    void 좋아요와_가까운_작품을_추천하고_표시한_작품은_빼고_이유를_단다() {
        like(sf1);
        like(sf2);
        like(romance1);
        jdbc.update("insert into user_watched (user_id, title_id) values (1, ?)", sf3);      // 본 작품
        like(sfOld);                                                                          // 보고 싶어요(좋아요) 한 작품
        dislike(horror1);

        TasteRecommender.Result r = taste.recommend(1, 5);
        List<Long> ids = r.picks().stream().map(p -> p.title().id()).toList();
        assertThat(r.coldStart()).isFalse();
        assertThat(ids).doesNotContain(sf1, sf2, romance1, sf3, sfOld, horror1)
                .contains(sfNew, romance2);
        // 🚫(공포)와 아주 비슷한 작품은 SF와 가까워도 뒤로
        assertThat(ids.indexOf(sfNew)).isLessThan(ids.contains(horrorish) ? ids.indexOf(horrorish) : Integer.MAX_VALUE);
        TasteRecommender.Pick romance = r.picks().stream().filter(p -> p.title().id() == romance2).findFirst().orElseThrow();
        assertThat(romance.becauseTitle()).isEqualTo("노트북");
        assertThat(r.byLike().get(romance1)).startsWith(romance2);
    }

    @Test
    void 구독_OTT를_정하면_그_OTT_작품만() {
        like(sf1);
        like(sf2);
        like(romance1);
        controller.setSubscriptions(new PersonalController.SubscriptionBody(List.of(337)));
        assertThat(taste.recommend(1, 10).picks()).extracting(p -> p.title().id()).containsExactly(romance2);
        controller.setSubscriptions(new PersonalController.SubscriptionBody(List.of()));
        assertThat(taste.recommend(1, 10).picks()).hasSizeGreaterThan(1);
    }

    @Test
    void 좋아요했지만_안_본_작품은_보고_싶어요_봤고_좋아요한_작품은_다시_볼까요() {
        like(sf1);                       // 아직 안 봄 → 보고 싶어요
        controller.addWatched(romance1);
        like(romance1);                  // 봤고 좋아요 → 다시 볼까요?
        controller.addWatched(sf2);      // 봤지만 좋아요는 안 함 → 어느 줄에도 없음
        dislike(horror1);

        PersonalController.PersonalRows rows = controller.rows();
        PersonalController.PersonalRow watchlist = rows.rows().stream().filter(r -> r.key().equals("watchlist")).findFirst().orElseThrow();
        assertThat(watchlist.items()).extracting(TitleCard::id).containsExactly(sf1);
        PersonalController.PersonalRow rewatch = rows.rows().stream().filter(r -> r.key().equals("rewatch")).findFirst().orElseThrow();
        assertThat(rewatch.items()).extracting(TitleCard::id).containsExactly(romance1);

        assertThat(details.find(romance1, 1).orElseThrow().watchedAt()).isNotNull();

        PersonalController.Library library = controller.library();
        assertThat(library.liked()).extracting(i -> i.title().id()).containsExactlyInAnyOrder(sf1, romance1);
        assertThat(library.toWatch()).extracting(i -> i.title().id()).containsExactly(sf1);
        assertThat(library.watched()).extracting(i -> i.title().id()).containsExactlyInAnyOrder(romance1, sf2);
        assertThat(library.disliked()).extracting(i -> i.title().id()).containsExactly(horror1);

        PersonalController.Marks marks = controller.marks();
        assertThat(marks.liked()).containsExactlyInAnyOrder(sf1, romance1);
        assertThat(marks.disliked()).containsExactly(horror1);
        assertThat(marks.watched()).containsExactlyInAnyOrder(romance1, sf2);

        controller.removeWatched(romance1);   // 봤어요만 지우면 좋아요는 남아 보고 싶어요로 옮겨 간다
        assertThat(controller.library().toWatch()).extracting(i -> i.title().id()).containsExactlyInAnyOrder(sf1, romance1);
    }

    @Test
    void 뜻으로_찾기는_가까운_순서이고_검색어의_사람이나_나라가_맞으면_올라간다() {
        float[] romanceQuery = vector(0, 1, 0);
        assertThat(semantic.search(romanceQuery, QueryHints.Hints.NONE, 2, false, 1L))
                .extracting(h -> h.title().id()).containsExactlyInAnyOrder(romance1, romance2);

        jdbc.update("update title set origin_countries = '{KR}' where id = ?", sfClassic);
        QueryHints.Hints korean = new QueryHints.Hints(null, List.of("KR"), List.of(), List.of(), List.of(), List.of(), null);
        assertThat(semantic.search(vector(1, 0, 0), korean, 1, false, 1L)).extracting(h -> h.title().id()).containsExactly(sfClassic);

        dislike(romance1);
        assertThat(semantic.search(romanceQuery, QueryHints.Hints.NONE, 3, false, 1L)).extracting(h -> h.title().id())
                .doesNotContain(romance1);

        controller.setSubscriptions(new PersonalController.SubscriptionBody(List.of(337)));
        assertThat(semantic.search(vector(1, 0, 0), QueryHints.Hints.NONE, 5, true, 1L)).extracting(h -> h.title().id())
                .containsExactly(romance2);
    }

    @Test
    void 검색어에서_종류_나라_장르_사람을_뽑는다() {
        jdbc.update("insert into genre (code, name_ko, sort) values ('ANIMATION', '애니메이션', 12), ('HORROR', '공포', 8) on conflict do nothing");
        long song = jdbc.queryForObject("insert into person (id, name) values (100, '송강호') returning id", Long.class);
        for (long id : List.of(sf1, sf2, sf3)) {
            jdbc.update("insert into title_credit (title_id, person_id, ord, role) values (?, ?, 0, 'CAST')", id, song);
        }
        QueryHints.Hints h = hints.parse("송강호 나오는 한국 공포 영화");
        assertThat(h.type()).isEqualTo("MOVIE");
        assertThat(h.countries()).containsExactly("KR");
        assertThat(h.genres()).containsExactly("HORROR");
        assertThat(h.persons()).containsExactly(song);

        QueryHints.Hints anime = hints.parse("일본 애니 드라마");
        assertThat(anime.type()).isEqualTo("TV");
        assertThat(anime.countries()).containsExactly("JP");
        assertThat(anime.genres()).contains("ANIMATION");
        assertThat(anime.persons()).isEmpty();

        // 제목이 들어 있으면 그 작품과 가까운 작품을 찾고 그 작품 자체는 뺀다
        jdbc.update("update rating_raw set vote_count = 5000 where title_id = ?", romance1);
        QueryHints.Hints likeNotebook = hints.parse("노트북 같은 영화");
        assertThat(likeNotebook.likeTitle()).isEqualTo(romance1);
        assertThat(semantic.search(vector(0, 0, 1), likeNotebook, 2, false, 1L)).extracting(h2 -> h2.title().id())
                .doesNotContain(romance1).contains(romance2);

        QueryHints.Hints byPerson = hints.parse("송강호");
        // 어느 장르와도 가깝지 않은 검색어(이름만)면 그 사람이 나온 작품이 먼저
        assertThat(semantic.search(vector(0, 0, 0), byPerson, 3, false, 1L)).extracting(h2 -> h2.title().id())
                .containsExactlyInAnyOrder(sf1, sf2, sf3);
    }

    @AfterEach
    void logout() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void 가족_구성원마다_표시와_추천이_따로다() {
        long sister = users.signup("sister", "동생", "password1").id();
        like(sf1);
        like(sf2);
        like(romance1);
        jdbc.update("insert into user_watched (user_id, title_id) values (?, ?)", sister, romance2);

        loginAs(sister);
        assertThat(taste.recommend(sister, 10).coldStart()).isTrue();          // 동생은 아직 좋아요가 없다
        assertThat(details.find(sf1, sister).orElseThrow().reaction()).isNull();
        assertThat(controller.library().watched()).extracting(i -> i.title().id()).containsExactly(romance2);
        controller.setSubscriptions(new PersonalController.SubscriptionBody(List.of(337)));

        loginAs(1);
        assertThat(details.find(sf1, 1).orElseThrow().reaction()).isEqualTo("LIKE");
        assertThat(controller.library().watched()).isEmpty();
        assertThat(controller.subscriptions()).isEmpty();                        // 구독도 사람마다
        assertThat(taste.recommend(1, 10).picks()).extracting(p -> p.title().id()).contains(romance2);
    }

    private void loginAs(long userId) {
        String name = jdbc.queryForObject("select username from app_user where id = ?", String.class, userId);
        AppPrincipal p = new AppPrincipal(userId, name, name, "x");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.TestingAuthenticationToken(p, null, "ROLE_USER"));
    }

    private void like(long id) {
        jdbc.update("insert into user_reaction (user_id, title_id, reaction) values (1, ?, 'LIKE')", id);
    }

    private void dislike(long id) {
        jdbc.update("insert into user_reaction (user_id, title_id, reaction) values (1, ?, 'DISLIKE')", id);
    }

    static float[] vector(double sf, double romance, double horror) {
        float[] v = new float[Embedder.DIMENSIONS];
        v[0] = (float) sf;
        v[1] = (float) romance;
        v[2] = (float) horror;
        v[3] = 0.01f;
        return Vectors.normalize(v);
    }

    private long title(int tmdbId, String name, int year, double sf, double romance, double horror) {
        long id = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, release_date, tmdb_popularity, poster_path,
                                   detail_fetched_at, norm_title, norm_original, choseong)
                values ('MOVIE', ?, ?, ?, make_date(?, 6, 1), ?, '/p.jpg', now(), ?, ?, ?) returning id
                """, Long.class, tmdbId, name, name, year, 100 - tmdbId, TitleNormalizer.normalize(name),
                TitleNormalizer.normalize(name), TitleNormalizer.choseong(name));
        jdbc.update("insert into rating_raw (title_id, source, score, vote_count) values (?, 'TMDB', 7.5, 2000)", id);
        jdbc.update("insert into title_embedding (title_id, model, input_hash, embedding) values (?, 'test', 'h', ?::vector)",
                id, Vectors.literal(vector(sf, romance, horror)));
        return id;
    }
}
