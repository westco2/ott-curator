package dev.seomyeongin.ott.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.domain.Provider;
import dev.seomyeongin.ott.domain.ProviderRepository;

/**
 * 홈 화면의 가로 줄들. 줄은 여기서 정의하고(제목 · 조건 · 정렬), 화면은 받은 순서대로 그리기만 한다.
 * 줄에 들어갈 작품이 너무 적으면 그 줄은 뺀다.
 */
@Service
public class HomeRows {

    /** TOP10: 순위 숫자를 크게 보여주는 줄, ROW: 일반 줄 */
    public enum Kind { TOP10, ROW }

    public record Row(String key, String title, String subtitle, Kind kind, List<TitleCard> items) {
    }

    private record Def(String key, String title, String subtitle, String where, String orderBy) {
    }

    static final int ROW_SIZE = 20;
    static final int MIN_ITEMS = 5;
    /** 홈에는 포스터가 있고 상세까지 받은 작품만 */
    private static final String BASE = "t.detail_fetched_at is not null and t.poster_path is not null";
    private static final String POPULAR = "t.tmdb_popularity desc nulls last, t.id";
    private static final String BEST = "q.quality_score desc nulls last, t.tmdb_popularity desc nulls last, t.id";
    /** 평점순 줄에서 표가 너무 적은 작품은 뺀다 */
    private static final String ENOUGH_VOTES = """
            exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >=
                    case r.source when 'IMDB' then 1000 else 100 end)""";

    private static final List<Def> THEMES = List.of(
            new Def("new-movies", "새로 나온 영화", "최근 90일 안에 개봉한 영화",
                    "t.type = 'MOVIE' and t.release_date between current_date - 90 and current_date", POPULAR),
            new Def("new-series", "새로 시작한 드라마", "최근 90일 안에 첫 방영",
                    "t.type = 'TV' and t.release_date between current_date - 90 and current_date", POPULAR),
            new Def("new-seasons", "새 시즌 공개", "최근 90일 안에 새 시즌이 나온 드라마", """
                    t.type = 'TV' and exists (select 1 from title_season s where s.title_id = t.id
                        and s.season_number > 1 and s.air_date between current_date - 90 and current_date)""",
                    POPULAR),
            new Def("review-favorites", "리뷰 호평작", "리뷰 분석에서 호평이 많은 작품",
                    "exists (select 1 from title_review_summary s where s.title_id = t.id and s.review_count >= 5 "
                            + "and s.wilson >= 0.6)",
                    "(select s.wilson from title_review_summary s where s.title_id = t.id) desc, t.id"),
            new Def("korean-series", "평점 높은 한국 드라마", null,
                    "t.type = 'TV' and 'KR' = any(t.origin_countries) and " + ENOUGH_VOTES, BEST),
            new Def("korean-movies", "평점 높은 한국 영화", null,
                    "t.type = 'MOVIE' and 'KR' = any(t.origin_countries) and " + ENOUGH_VOTES, BEST),
            new Def("hidden-gems", "숨은 명작", "평점은 높은데 덜 알려진 작품",
                    "q.quality_score >= 0.9 and q.popularity_pct < 0.5", BEST),
            new Def("true-story", "실화 바탕", null, tag("based_true_story") + " and " + ENOUGH_VOTES, BEST),
            new Def("webtoon", "만화 · 웹툰 원작", null, tag("based_comic") + " and " + ENOUGH_VOTES, BEST),
            new Def("time-slip", "타임슬립 · 회귀", null,
                    "(" + tag("time_travel") + " or " + tag("reincarnation") + ")", POPULAR),
            new Def("heartwarming", "마음이 따뜻해지는", null, tag("mood_heartwarming") + " and " + ENOUGH_VOTES, BEST));

    private final TitleQueryRepository titles;
    private final ProviderRepository providers;

    public HomeRows(TitleQueryRepository titles, ProviderRepository providers) {
        this.titles = titles;
        this.providers = providers;
    }

    public List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        for (Provider p : providers.findByEnabledTrueOrderByDisplayPriorityAsc()) {
            List<TitleCard> items = titles.cards(BASE + " and exists (select 1 from title_provider tp "
                    + "where tp.title_id = t.id and tp.provider_id = :provider)", POPULAR,
                    Map.of("provider", p.getId()), 10, 0);
            if (items.size() >= MIN_ITEMS) {
                rows.add(new Row("top10-" + p.getId(), p.getName() + " 인기 TOP 10", "TMDB 인기도 기준", Kind.TOP10, items));
            }
        }
        for (Def d : THEMES) {
            List<TitleCard> items = titles.cards(BASE + " and " + d.where(), d.orderBy(), Map.of(), ROW_SIZE, 0);
            if (items.size() >= MIN_ITEMS) {
                rows.add(new Row(d.key(), d.title(), d.subtitle(), Kind.ROW, items));
            }
        }
        return rows;
    }

    private static String tag(String code) {
        return "exists (select 1 from title_tag tt join tag on tag.id = tt.tag_id where tt.title_id = t.id "
                + "and tag.code = '" + code + "')";
    }
}
