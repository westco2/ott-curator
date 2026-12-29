package dev.seomyeongin.ott.source.tmdb;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.seomyeongin.ott.domain.Monetization;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Credit;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Credit.Role;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Named;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.ProviderOffer;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Review;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Season;
import tools.jackson.databind.JsonNode;

/**
 * TMDB 상세 JSON → {@link TitleDetail}. 영화와 드라마는 필드 이름과 구조가 다르다.
 * <ul>
 *   <li>제목: title / name, 개봉: release_date / first_air_date</li>
 *   <li>키워드: keywords.keywords / keywords.results</li>
 *   <li>감독: credits.crew(job=Director) / created_by + aggregate_credits</li>
 * </ul>
 */
public final class TmdbDetailMapper {

    static final int MAX_CAST = 10;

    private TmdbDetailMapper() {
    }

    public static TitleDetail map(long titleId, TitleType type, JsonNode root, String region) {
        return map(titleId, type, root, root.path("reviews"), region);
    }

    /** reviewsPage: 따로 요청한 /reviews 응답 (언어 필터 없이 받아야 해서 상세와 분리) */
    public static TitleDetail map(long titleId, TitleType type, JsonNode root, JsonNode reviewsPage, String region) {
        boolean movie = type == TitleType.MOVIE;
        return new TitleDetail(
                titleId, type, root.path("id").asInt(), false,
                text(root.path("external_ids").path("imdb_id")),
                text(root.path(movie ? "title" : "name")),
                text(root.path(movie ? "original_title" : "original_name")),
                englishTitle(root.path("translations").path("translations"), movie ? "title" : "name"),
                text(root.path("original_language")),
                text(root.path("overview")),
                date(root.path(movie ? "release_date" : "first_air_date")),
                movie ? positiveInt(root.path("runtime")) : firstPositive(root.path("episode_run_time")),
                movie ? null : positiveInt(root.path("number_of_seasons")),
                movie ? null : positiveInt(root.path("number_of_episodes")),
                text(root.path("poster_path")),
                text(root.path("backdrop_path")),
                countries(root, movie),
                root.path("popularity").isNumber() ? root.path("popularity").asDouble() : null,
                root.path("vote_average").isNumber() ? root.path("vote_average").asDouble() : null,
                root.path("vote_count").isNumber() ? root.path("vote_count").asInt() : null,
                named(root.path("genres")),
                named(root.path("keywords").path(movie ? "keywords" : "results")),
                movie ? movieCredits(root.path("credits")) : tvCredits(root),
                providers(root.path("watch/providers").path("results").path(region)),
                reviews(reviewsPage.path("results")),
                movie ? List.of() : seasons(root.path("seasons")));
    }

    /** 영어 제목 (미국 표기 먼저). 원제가 영어인 작품은 TMDB가 비워 두는 일이 많은데, 그때는 원제로 찾을 수 있다 */
    private static String englishTitle(JsonNode translations, String field) {
        String found = null;
        for (JsonNode t : translations) {
            String title = text(t.path("data").path(field));
            if (title == null || !"en".equals(t.path("iso_639_1").asString())) {
                continue;
            }
            if ("US".equals(t.path("iso_3166_1").asString())) {
                return title;
            }
            found = found == null ? title : found;
        }
        return found;
    }

    private static List<Season> seasons(JsonNode array) {
        List<Season> result = new ArrayList<>();
        for (JsonNode s : array) {
            if (!s.path("season_number").isNumber()) {
                continue;
            }
            double vote = s.path("vote_average").asDouble(0);
            result.add(new Season(s.path("season_number").asInt(), text(s.path("name")), date(s.path("air_date")),
                    s.path("episode_count").isNumber() ? s.path("episode_count").asInt() : null,
                    vote > 0 ? vote : null));
        }
        return result;
    }

    private static List<String> countries(JsonNode root, boolean movie) {
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode c : root.path("origin_country")) {
            result.add(c.asString());
        }
        if (movie && result.isEmpty()) {
            for (JsonNode c : root.path("production_countries")) {
                result.add(c.path("iso_3166_1").asString());
            }
        }
        return List.copyOf(result);
    }

    private static List<Named> named(JsonNode array) {
        List<Named> result = new ArrayList<>();
        for (JsonNode n : array) {
            result.add(new Named(n.path("id").asInt(), n.path("name").asString()));
        }
        return result;
    }

    private static List<Credit> movieCredits(JsonNode credits) {
        List<Credit> result = new ArrayList<>();
        int order = 0;
        for (JsonNode c : credits.path("crew")) {
            if ("Director".equals(c.path("job").asString())) {
                result.add(person(c, Role.DIRECTOR, order++, null));
            }
        }
        addCast(result, credits.path("cast"), c -> text(c.path("character")));
        return dedupe(result);
    }

    private static List<Credit> tvCredits(JsonNode root) {
        List<Credit> result = new ArrayList<>();
        int order = 0;
        for (JsonNode c : root.path("created_by")) {
            result.add(person(c, Role.CREATOR, order++, null));
        }
        // aggregate_credits: 시즌 전체 출연진. 배역은 roles[0].character
        addCast(result, root.path("aggregate_credits").path("cast"),
                c -> text(c.path("roles").path(0).path("character")));
        return dedupe(result);
    }

    private static void addCast(List<Credit> result, JsonNode cast, java.util.function.Function<JsonNode, String> character) {
        int count = 0;
        for (JsonNode c : cast) {
            if (count >= MAX_CAST) {
                break;
            }
            result.add(person(c, Role.CAST, count++, character.apply(c)));
        }
    }

    private static Credit person(JsonNode c, Role role, int order, String character) {
        return new Credit(c.path("id").asInt(), c.path("name").asString(), text(c.path("profile_path")), role, order,
                character);
    }

    /** 같은 사람이 같은 역할로 두 번 나오는 경우(공동 감독 표기 등) 제거 */
    private static List<Credit> dedupe(List<Credit> credits) {
        Map<String, Credit> unique = new java.util.LinkedHashMap<>();
        for (Credit c : credits) {
            unique.putIfAbsent(c.personId() + ":" + c.role(), c);
        }
        return List.copyOf(unique.values());
    }

    private static List<ProviderOffer> providers(JsonNode regionNode) {
        List<ProviderOffer> result = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : regionNode.properties()) {
            Monetization.fromTmdbKey(e.getKey()).ifPresent(m -> {
                for (JsonNode p : e.getValue()) {
                    result.add(new ProviderOffer(p.path("provider_id").asInt(), m));
                }
            });
        }
        return result;
    }

    private static List<Review> reviews(JsonNode results) {
        List<Review> result = new ArrayList<>();
        for (JsonNode r : results) {
            String content = text(r.path("content"));
            if (content == null) {
                continue;
            }
            result.add(new Review(r.path("id").asString(), text(r.path("author")), content, text(r.path("url")),
                    instant(r.path("created_at"))));
        }
        return result;
    }

    private static String text(JsonNode n) {
        if (n.isMissingNode() || n.isNull()) {
            return null;
        }
        String s = n.asString();
        return s.isBlank() ? null : s;
    }

    private static LocalDate date(JsonNode n) {
        String s = text(n);
        try {
            return s == null ? null : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Instant instant(JsonNode n) {
        String s = text(n);
        try {
            return s == null ? null : Instant.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Integer positiveInt(JsonNode n) {
        return n.isNumber() && n.asInt() > 0 ? n.asInt() : null;
    }

    private static Integer firstPositive(JsonNode array) {
        for (JsonNode n : array) {
            if (n.asInt() > 0) {
                return n.asInt();
            }
        }
        return null;
    }
}
