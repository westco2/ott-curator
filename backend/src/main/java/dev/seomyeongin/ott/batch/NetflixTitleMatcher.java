package dev.seomyeongin.ott.batch;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.normalize.TitleNormalizer;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import tools.jackson.databind.JsonNode;

/**
 * 넷플릭스 TOP 10의 영어 제목 → 우리 카탈로그 작품.
 * <ol>
 *   <li>TMDB를 영어로 검색해(SEARCH_PAGES페이지까지) 후보를 모은다.</li>
 *   <li>제목이 <b>정확히 같은</b> 후보만 인정한다: 영어 제목 · 원제 · 나라별 다른 제목 중 하나가 같아야 한다
 *       (대소문자 · 띄어쓰기 · 문장부호 무시). TMDB 검색은 일부만 겹쳐도 결과에 넣기 때문에
 *       ("The Eyes" → The Hills Have Eyes) 첫 결과를 그대로 쓰면 엉뚱한 작품과 이어진다.</li>
 *   <li>그중 우리 DB에서 넷플릭스로 볼 수 있는 작품만 남기고, 여럿이면 순위에 처음 오른 주와 공개일이 가까운 것.
 *       오래된 작품도 다시 순위에 오르므로(인터스텔라 등) 공개일로 거르지는 않는다.</li>
 *   <li>없으면 연결하지 않고 이유만 남긴다 — 틀린 작품이 보이는 것보다 비어 있는 편이 낫다.</li>
 * </ol>
 */
@Component
public class NetflixTitleMatcher {

    private static final Logger log = LoggerFactory.getLogger(NetflixTitleMatcher.class);

    /** 한 페이지 20편 */
    static final int SEARCH_PAGES = 3;
    /** 넷플릭스에 없는 후보도 다른 제목까지 확인할 개수 (이유를 정확히 적으려고: TMDB에는 있는데 한국 넷플릭스 정보가 없음) */
    static final int ALT_CHECK_OTHERS = 5;
    static final int NETFLIX_PROVIDER_ID = 8;

    /** 못 찾은 이유 */
    public enum Miss {
        /** TMDB에 같은 제목 작품은 있는데 우리 카탈로그에 한국 넷플릭스 작품으로 없다 */
        NOT_IN_CATALOG,
        /** TMDB에서 제목이 정확히 같은 작품을 못 찾았다 */
        NOT_ON_TMDB
    }

    public record Result(Integer tmdbId, Miss miss) {
        static Result found(int id) {
            return new Result(id, null);
        }
    }

    private record Candidate(int id, LocalDate date) {
    }

    private final TmdbClient tmdb;
    private final JdbcTemplate jdbc;

    public NetflixTitleMatcher(TmdbClient tmdb, JdbcTemplate jdbc) {
        this.tmdb = tmdb;
        this.jdbc = jdbc;
    }

    public Result match(String category, String showTitle, LocalDate firstWeek) {
        TitleType type = category.equals("FILMS") ? TitleType.MOVIE : TitleType.TV;
        String key = TitleNormalizer.normalize(showTitle);
        List<Candidate> onNetflix = new ArrayList<>();
        boolean existsOnTmdb = false;
        int othersChecked = 0;
        for (int page = 1; page <= SEARCH_PAGES; page++) {
            JsonNode result = tmdb.searchEnglish(type, showTitle, page);
            for (JsonNode r : result.path("results")) {
                int id = r.path("id").asInt();
                boolean netflix = onNetflix(id, type);
                boolean same = sameTitle(key, r.path("title").asString(""), r.path("name").asString(""),
                        r.path("original_title").asString(""), r.path("original_name").asString(""));
                if (!same && (netflix || othersChecked++ < ALT_CHECK_OTHERS)) {
                    same = sameAlternative(key, type, id);
                }
                if (!same) {
                    continue;
                }
                existsOnTmdb = true;
                if (netflix) {
                    onNetflix.add(new Candidate(id, date(r)));
                }
            }
            if (page >= result.path("total_pages").asInt(0)) {
                break;
            }
        }
        if (!onNetflix.isEmpty()) {
            LocalDate ref = firstWeek != null ? firstWeek : LocalDate.now();
            return Result.found(onNetflix.stream()
                    .min(Comparator.comparingLong(c -> c.date() == null ? Long.MAX_VALUE : Math.abs(ChronoUnit.DAYS.between(c.date(), ref))))
                    .orElseThrow().id());
        }
        Miss miss = existsOnTmdb ? Miss.NOT_IN_CATALOG : Miss.NOT_ON_TMDB;
        log.info("넷플릭스 제목 연결 안 함 ({}): [{}] {}", miss, category, showTitle);
        return new Result(null, miss);
    }

    static boolean sameTitle(String key, String... names) {
        if (key == null) {
            return false;
        }
        for (String n : names) {
            if (n != null && !n.isBlank() && key.equals(TitleNormalizer.normalize(n))) {
                return true;
            }
        }
        return false;
    }

    private boolean sameAlternative(String key, TitleType type, int id) {
        try {
            JsonNode alt = tmdb.alternativeTitles(type, id);
            Set<String> names = new HashSet<>();
            for (JsonNode t : alt.path(type == TitleType.MOVIE ? "titles" : "results")) {
                names.add(t.path("title").asString(""));
            }
            return sameTitle(key, names.toArray(String[]::new));
        } catch (RuntimeException e) {
            log.warn("TMDB 다른 제목 조회 실패 {} {}: {}", type, id, e.toString());
            return false;
        }
    }

    private boolean onNetflix(int tmdbId, TitleType type) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from title t join title_provider tp on tp.title_id = t.id
                               where t.tmdb_id = ? and t.type = ? and tp.provider_id = ?)""",
                Boolean.class, tmdbId, type.name(), NETFLIX_PROVIDER_ID));
    }

    private static LocalDate date(JsonNode r) {
        String d = r.path("release_date").asString(r.path("first_air_date").asString(""));
        try {
            return d.isBlank() ? null : LocalDate.parse(d);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
