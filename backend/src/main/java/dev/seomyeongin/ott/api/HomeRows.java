package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;

/**
 * 홈 화면의 가로 줄들. 맨 위는 넷플릭스 공식 한국 TOP 10, 그 아래는 주제별 줄. 줄은 여기서 정의하고(제목 · 조건 · 정렬), 화면은 받은 순서대로 그리기만 한다.
 * 줄에 들어갈 작품이 너무 적으면 그 줄은 뺀다.
 */
@Service
public class HomeRows {

    /** TOP10: 순위 숫자를 크게 보여주는 줄, ROW: 일반 줄 */
    public enum Kind { TOP10, ROW }

    /** ranks: TOP10 줄에서 각 작품의 실제 순위 (연결 안 된 작품이 빠지면 1, 2, 4…처럼 건너뛸 수 있다) */
    public record Row(String key, String title, String subtitle, Kind kind, List<TitleCard> items, List<Integer> ranks) {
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
            new Def("major-awards", "주요 시상식 수상작", "아카데미 · 칸 · 에미 · 백상 등 (위키데이터)",
                    "exists (select 1 from title_award a where a.title_id = t.id and a.result = 'WON' and a.ceremony is not null)",
                    "(select count(distinct a.award_qid) from title_award a where a.title_id = t.id and a.result = 'WON' "
                            + "and a.ceremony is not null) desc, " + BEST),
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

    private static final DateTimeFormatter PERIOD = DateTimeFormatter.ofPattern("M/d");

    private final TitleQueryRepository titles;
    private final JdbcClient jdbc;

    public HomeRows(TitleQueryRepository titles, JdbcClient jdbc) {
        this.titles = titles;
        this.jdbc = jdbc;
    }

    public List<Row> rows() {
        List<Row> rows = new ArrayList<>(netflixTop10());
        for (Def d : THEMES) {
            List<TitleCard> items = titles.cards(BASE + " and " + d.where(), d.orderBy(), Map.of(), ROW_SIZE, 0);
            if (items.size() >= MIN_ITEMS) {
                rows.add(new Row(d.key(), d.title(), d.subtitle(), Kind.ROW, items, null));
            }
        }
        return rows;
    }

    /** 넷플릭스 공식 한국 주간 TOP 10 (시리즈 · 영화). 가장 최근 주 기준. */
    private List<Row> netflixTop10() {
        LocalDate week = jdbc.sql("select max(week) from netflix_top10").query(LocalDate.class).optional().orElse(null);
        if (week == null) {
            return List.of();
        }
        String period = PERIOD.format(week.minusDays(6)) + "~" + PERIOD.format(week);
        List<Row> rows = new ArrayList<>();
        for (String[] c : new String[][] { { "TV", "시리즈" }, { "FILMS", "영화" } }) {
            Map<Long, Integer> rankById = new HashMap<>();
            jdbc.sql("""
                    select m.title_id, min(n.rank) from netflix_top10 n join netflix_title_map m using (category, show_title)
                    where n.week = ? and n.category = ? and m.title_id is not null group by m.title_id
                    """).params(week, c[0]).query((rs, i) -> rankById.put(rs.getLong(1), rs.getInt(2))).list();
            if (rankById.size() < MIN_ITEMS) {
                continue;
            }
            List<TitleCard> items = titles.cards("t.id in (:ids)", "t.id", Map.of("ids", rankById.keySet()), 10, 0)
                    .stream().sorted(java.util.Comparator.comparing(t -> rankById.get(t.id()))).toList();
            rows.add(new Row("netflix-top10-" + c[0].toLowerCase(), "넷플릭스 " + c[1] + " TOP 10",
                    "넷플릭스 공식 한국 주간 순위 · " + period, Kind.TOP10, items,
                    items.stream().map(t -> rankById.get(t.id())).toList()));
        }
        return rows;
    }

    private static String tag(String code) {
        return "exists (select 1 from title_tag tt join tag on tag.id = tt.tag_id where tt.title_id = t.id "
                + "and tag.code = '" + code + "')";
    }
}
