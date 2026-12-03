package dev.seomyeongin.ott.me;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.normalize.TitleNormalizer;

/**
 * 뜻으로 찾기 보조: 검색어에서 종류 · 나라 · 장르 · 태그 · 사람 이름을 규칙으로 뽑는다 (모델을 부르지 않아 빠르다).
 * 임베딩은 "분위기"는 잘 잡지만 "송강호", "한국 영화" 같은 조건은 약해서, 뽑은 조건이 맞는 작품에 점수를 더한다 (거르지는 않는다).
 */
@Component
public class QueryHints {

    /** likeTitle: 검색어에 나온 작품 ("기생충 같은 영화") → 그 작품 임베딩을 검색어와 섞는다 */
    public record Hints(String type, List<String> countries, List<String> genres, List<Long> tags, List<Long> persons,
            List<String> personNames, Long likeTitle) {
        public static final Hints NONE = new Hints(null, List.of(), List.of(), List.of(), List.of(), List.of(), null);
    }

    static final Map<String, String> COUNTRY_WORDS = new LinkedHashMap<>();
    static {
        for (String w : List.of("한국", "국내", "국산", "K-", "케이")) COUNTRY_WORDS.put(w, "KR");
        for (String w : List.of("일본", "일드", "재팬")) COUNTRY_WORDS.put(w, "JP");
        for (String w : List.of("미국", "할리우드", "헐리우드", "미드")) COUNTRY_WORDS.put(w, "US");
        for (String w : List.of("영국", "영드")) COUNTRY_WORDS.put(w, "GB");
        for (String w : List.of("중국", "중드")) COUNTRY_WORDS.put(w, "CN");
        COUNTRY_WORDS.put("대만", "TW");
        COUNTRY_WORDS.put("홍콩", "HK");
        COUNTRY_WORDS.put("프랑스", "FR");
        COUNTRY_WORDS.put("스페인", "ES");
        COUNTRY_WORDS.put("인도", "IN");
        COUNTRY_WORDS.put("태국", "TH");
        COUNTRY_WORDS.put("독일", "DE");
    }
    /** "드라마"는 장르보다 시리즈라는 뜻으로 많이 쓴다 */
    static final Set<String> SERIES_WORDS = Set.of("드라마", "시리즈", "미드", "일드", "영드", "중드", "예능", "시즌");
    static final Set<String> TAG_PART_STOP = Set.of("배경", "영상", "주인공", "시리즈", "속편", "이야기", "작품");

    private final JdbcClient jdbc;
    private volatile List<Object[]> tagCache;
    private volatile List<String[]> genreCache;

    public QueryHints(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Hints parse(String query) {
        String q = query.strip();
        String compact = q.replaceAll("\\s+", "").toLowerCase();

        String type = null;
        if (SERIES_WORDS.stream().anyMatch(compact::contains)) type = "TV";
        else if (compact.contains("영화")) type = "MOVIE";

        List<String> countries = new ArrayList<>();
        COUNTRY_WORDS.forEach((word, code) -> {
            if (compact.contains(word.toLowerCase()) && !countries.contains(code)) countries.add(code);
        });

        List<String> genres = new ArrayList<>();
        for (String[] g : genres()) {
            if ("DRAMA".equals(g[0])) continue;   // 위 SERIES_WORDS 참고
            for (String part : g[1].split("·")) {
                if (part.length() >= 2 && compact.contains(part.toLowerCase())) {
                    genres.add(g[0]);
                    break;
                }
            }
            if ("ANIMATION".equals(g[0]) && compact.contains("애니") && !genres.contains("ANIMATION")) genres.add("ANIMATION");
        }

        List<Long> tags = new ArrayList<>();
        for (Object[] t : tags()) {
            String name = ((String) t[1]).replaceAll("\\s+", "").toLowerCase();
            boolean hit = compact.contains(name);
            if (!hit) {
                for (String part : name.split("·")) {
                    if (part.length() >= 2 && !TAG_PART_STOP.contains(part) && compact.contains(part)) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) tags.add((Long) t[0]);
        }

        // 사람 이름: 3편 이상 참여한 사람 중 이름이 검색어 안에 있는 사람 (한글 2자 · 그 밖 4자 이상)
        List<Long> persons = new ArrayList<>();
        List<String> names = new ArrayList<>();
        jdbc.sql("""
                select p.id, p.name from person p
                where length(p.name) >= 2 and position(lower(replace(p.name, ' ', '')) in :q) > 0
                  and (p.name ~ '^[가-힣]+$' or length(p.name) >= 4)
                  and (select count(*) from title_credit c where c.person_id = p.id) >= 3
                order by length(p.name) desc limit 5
                """).param("q", compact).query((rs, i) -> {
            persons.add(rs.getLong(1));
            return names.add(rs.getString(2));
        }).list();
        // 작품 제목: 3자 이상이고 표가 많은 작품 중 검색어 안에 제목이 그대로 있는 가장 긴 것
        Long likeTitle = jdbc.sql("""
                select t.id from title t
                join title_embedding e on e.title_id = t.id
                where length(t.norm_title) >= 3 and position(t.norm_title in :q) > 0
                  and exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >= 500)
                order by length(t.norm_title) desc, t.tmdb_popularity desc nulls last limit 1
                """).param("q", TitleNormalizer.normalize(q)).query(Long.class).optional().orElse(null);
        return new Hints(type, countries, genres, tags, persons, names, likeTitle);
    }

    private List<String[]> genres() {
        if (genreCache == null) {
            genreCache = jdbc.sql("select code, name_ko from genre").query((rs, i) -> new String[] { rs.getString(1), rs.getString(2) }).list();
        }
        return genreCache;
    }

    private List<Object[]> tags() {
        if (tagCache == null) {
            tagCache = jdbc.sql("select id, name_ko from tag where active").query((rs, i) -> new Object[] { rs.getLong(1), rs.getString(2) }).list();
        }
        return tagCache;
    }
}
