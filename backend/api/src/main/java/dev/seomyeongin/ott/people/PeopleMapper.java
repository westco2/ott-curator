package dev.seomyeongin.ott.people;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.seomyeongin.ott.domain.TitleType;
import tools.jackson.databind.JsonNode;

/**
 * TMDB 응답 → 화면용 사람 목록. (네트워크 없이 테스트할 수 있게 변환만 한다)
 * <ul>
 *   <li>작품 전체 크레딧: 제작진은 감독 · 각본 · 원작 · 음악 · 촬영만, 사람마다 한 줄로 합친다 (예: "감독 · 각본")</li>
 *   <li>사람의 작품: 토크쇼 · 뉴스 출연과 "본인" 역할은 뺀다 (배우 필모그래피에 섞이면 쓸모가 없다)</li>
 * </ul>
 */
public final class PeopleMapper {

    /** 출연진이 수백 명인 긴 드라마도 있어 화면에는 이만큼까지 */
    static final int MAX_CAST = 150;

    /** TMDB job → 한글 이름. 순서가 곧 화면 순서 (감독이 먼저) */
    private static final Map<String, String> JOBS = new LinkedHashMap<>();
    static {
        JOBS.put("Director", "감독");
        JOBS.put("Screenplay", "각본");
        JOBS.put("Writer", "각본");
        JOBS.put("Teleplay", "각본");
        JOBS.put("Novel", "원작");
        JOBS.put("Author", "원작");
        JOBS.put("Original Story", "원작");
        JOBS.put("Comic Book", "원작");
        JOBS.put("Original Music Composer", "음악");
        JOBS.put("Music", "음악");
        JOBS.put("Director of Photography", "촬영");
    }
    private static final List<String> LABEL_ORDER = List.of("크리에이터", "감독", "각본", "원작", "음악", "촬영");

    /** 토크쇼(10767) · 뉴스(10763) */
    private static final Set<Integer> SKIP_TV_GENRES = Set.of(10767, 10763);
    private static final Pattern SELF = Pattern.compile("^(self|himself|herself|themselves|본인)\\b.*", Pattern.CASE_INSENSITIVE);

    private PeopleMapper() {
    }

    public record Person(int id, String name, String profilePath, String role) {
    }

    public record FullCredits(List<Person> crew, List<Person> cast) {
    }

    /** 사람이 참여한 작품 하나. cast = 출연 (아니면 제작진) */
    public record Work(TitleType type, int tmdbId, String role, boolean cast, double popularity) {
    }

    public record PersonInfo(int id, String name, String profilePath, String knownFor, List<Work> works) {
    }

    public static FullCredits credits(JsonNode root, TitleType type) {
        boolean movie = type == TitleType.MOVIE;
        // 제작진: 사람마다 맡은 일을 모은다
        Map<Integer, Person> people = new LinkedHashMap<>();
        Map<Integer, Set<String>> labels = new LinkedHashMap<>();
        Map<Integer, Integer> episodes = new LinkedHashMap<>();
        for (JsonNode c : root.path("crew")) {
            List<String> jobs = new ArrayList<>();
            if (movie) {
                jobs.add(c.path("job").asString(""));
            } else {
                c.path("jobs").forEach(j -> jobs.add(j.path("job").asString("")));
            }
            for (String job : jobs) {
                String label = JOBS.get(job);
                if (label == null) {
                    continue;
                }
                int id = c.path("id").asInt();
                people.putIfAbsent(id, new Person(id, c.path("name").asString(""), text(c.path("profile_path")), null));
                labels.computeIfAbsent(id, k -> new LinkedHashSet<>()).add(label);
                episodes.merge(id, c.path("total_episode_count").asInt(0), Math::max);
            }
        }
        List<Person> crew = new ArrayList<>();
        people.forEach((id, p) -> crew.add(new Person(id, p.name(), p.profilePath(), String.join(" · ", sorted(labels.get(id))))));
        // 가장 중요한 일(감독 > 각본 > …) 순, 같은 일이면 드라마는 맡은 회차가 많은 사람부터
        crew.sort(Comparator.comparingInt((Person p) -> LABEL_ORDER.indexOf(p.role().split(" · ")[0]))
                .thenComparing(p -> -episodes.getOrDefault(p.id(), 0)));

        List<Person> cast = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        for (JsonNode c : root.path("cast")) {
            int id = c.path("id").asInt();
            if (!seen.add(id)) {
                continue;
            }
            String character = movie ? text(c.path("character")) : text(c.path("roles").path(0).path("character"));
            cast.add(new Person(id, c.path("name").asString(""), text(c.path("profile_path")), character));
            if (cast.size() >= MAX_CAST) {
                break;
            }
        }
        return new FullCredits(crew, cast);
    }

    public static PersonInfo person(JsonNode root) {
        Map<String, Work> works = new LinkedHashMap<>();
        JsonNode credits = root.path("combined_credits");
        for (JsonNode c : credits.path("cast")) {
            TitleType type = type(c);
            if (type == null || isSkipped(c, type)) {
                continue;
            }
            String character = text(c.path("character"));
            add(works, new Work(type, c.path("id").asInt(), character == null ? "출연" : character, true,
                    c.path("popularity").asDouble(0)));
        }
        for (JsonNode c : credits.path("crew")) {
            TitleType type = type(c);
            String label = JOBS.get(c.path("job").asString(""));
            if (type == null || label == null) {
                continue;
            }
            add(works, new Work(type, c.path("id").asInt(), label, false, c.path("popularity").asDouble(0)));
        }
        return new PersonInfo(root.path("id").asInt(), root.path("name").asString(""), text(root.path("profile_path")),
                knownFor(root.path("known_for_department").asString("")), List.copyOf(works.values()));
    }

    /** 같은 작품에 출연도 하고 감독도 했으면 한 줄로 ("감독 · 배역") */
    private static void add(Map<String, Work> works, Work w) {
        works.merge(w.type() + ":" + w.tmdbId(), w, (a, b) -> a.role().equals(b.role()) ? a
                : new Work(a.type(), a.tmdbId(), a.role() + " · " + b.role(), a.cast() && b.cast(), a.popularity()));   // 배역만일 때만 cast (화면이 "… 역"을 붙인다)
    }

    private static boolean isSkipped(JsonNode c, TitleType type) {
        String character = c.path("character").asString("");
        if (SELF.matcher(character.strip()).matches()) {
            return true;
        }
        if (type == TitleType.TV) {
            for (JsonNode g : c.path("genre_ids")) {
                if (SKIP_TV_GENRES.contains(g.asInt())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static TitleType type(JsonNode c) {
        return switch (c.path("media_type").asString("")) {
            case "movie" -> TitleType.MOVIE;
            case "tv" -> TitleType.TV;
            default -> null;
        };
    }

    private static String knownFor(String department) {
        return switch (department) {
            case "Acting" -> "배우";
            case "Directing" -> "감독";
            case "Writing" -> "작가";
            case "Sound" -> "음악";
            case "Camera" -> "촬영";
            case "Production" -> "제작";
            default -> department.isBlank() ? null : department;
        };
    }

    private static List<String> sorted(Set<String> labels) {
        return labels.stream().sorted(Comparator.comparingInt(LABEL_ORDER::indexOf)).toList();
    }

    private static String text(JsonNode n) {
        if (n.isMissingNode() || n.isNull()) {
            return null;
        }
        String s = n.asString();
        return s.isBlank() ? null : s;
    }
}
