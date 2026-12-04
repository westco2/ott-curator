package dev.seomyeongin.ott.tagging;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.review.LlmRequest;
import dev.seomyeongin.ott.review.OllamaLlm;

/**
 * 줄거리 · 장르 · TMDB 키워드 · 리뷰 요약을 보고 태그 사전(tags.tsv → tag 테이블)의 code 중에서만 태그를 고른다.
 * TMDB 키워드가 거의 없는 한국 작품과, 키워드로는 잡히지 않는 분위기 · 시기 · 누구와 볼까 태그를 채우려는 것.
 * 기본은 로컬 Ollama(리뷰 분석과 같은 모델, 비용 0). 태그 목록은 system에 두어 작품마다 같은 앞부분을 재사용한다.
 */
@Service
public class TitleTagger {

    /** 제작 국가 등으로 이미 알 수 있어 LLM에게 맡기지 않는 태그 (모든 한국 작품에 한국 배경이 붙는 걸 막는다) */
    static final Set<String> EXCLUDED = Set.of("setting_korea", "setting_japan", "setting_usa", "setting_europe",
            "setting_china", "woman_director", "post_credits");

    /** 이보다 확신도가 낮은 태그는 버린다 */
    public static final double MIN_CONFIDENCE = 0.6;
    static final int MAX_TAGS = 12;
    /** 형식 제약으로 빈 배열을 막는다: 실측에서 gemma가 무한도전 · 나 혼자 산다처럼 정보가 넉넉한 예능에도 []를 냈다 */
    static final int MIN_TAGS = 3;

    private final OllamaLlm llm;
    private final JdbcTemplate jdbc;
    private final String model;

    public TitleTagger(OllamaLlm llm, JdbcTemplate jdbc, @Value("${ott.tag.model:${ott.llm.review-model}}") String model) {
        this.llm = llm;
        this.jdbc = jdbc;
        this.model = model;
    }

    public String model() {
        return model;
    }

    /** 사전에서 켜진 태그 (분류 순) */
    public record Dictionary(Map<String, String> nameByCode, Map<String, String> categoryByCode) {

        Set<String> codes() {
            return nameByCode.keySet();
        }
    }

    public Dictionary dictionary() {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, String> categories = new LinkedHashMap<>();
        jdbc.query("""
                select code, name_ko, category from tag where active and code <> all(?)
                order by array_position(array['FORMAT','SOURCE','THEME','SETTING','MOOD','OCCASION','AUDIENCE','STYLE','CAUTION'],
                                        category::text), code
                """, rs -> {
            names.put(rs.getString(1), rs.getString(2));
            categories.put(rs.getString(1), rs.getString(3));
        }, (Object) EXCLUDED.toArray(String[]::new));
        return new Dictionary(names, categories);
    }

    public String system(Dictionary dict) {
        Map<String, List<String>> byCategory = new LinkedHashMap<>();
        dict.nameByCode().forEach((code, name) -> byCategory
                .computeIfAbsent(dict.categoryByCode().get(code), k -> new ArrayList<>()).add(code + " = " + name));
        StringBuilder list = new StringBuilder();
        byCategory.forEach((category, lines) -> {
            list.append("[").append(CATEGORY_KO.getOrDefault(category, category)).append("]\n");
            lines.forEach(l -> list.append(l).append('\n'));
        });
        return SYSTEM.formatted(MIN_CONFIDENCE, list);
    }

    private static final Map<String, String> CATEGORY_KO = Map.of(
            "FORMAT", "FORMAT 형식", "SOURCE", "SOURCE 원작", "THEME", "THEME 소재 · 이야기",
            "SETTING", "SETTING 배경", "MOOD", "MOOD 분위기", "OCCASION", "OCCASION 시기 · 기념일",
            "AUDIENCE", "AUDIENCE 누구와 볼까", "STYLE", "STYLE 기타", "CAUTION", "CAUTION 주의");

    static final String SYSTEM = """
            너는 OTT 작품 큐레이션 사이트의 편집자다. 작품 정보를 읽고 아래 태그 목록의 code 중에서 이 작품에 맞는 태그를 고른다.

            규칙
            - 목록에 있는 code만 쓴다. 새 태그를 만들지 않는다.
            - 줄거리 · 장르 · 키워드 · 리뷰 요약에 근거가 있는 태그만 고른다. 제목만 보고 짐작하지 않는다.
              잘 아는 유명 작품이라면 알고 있는 내용도 근거로 써도 된다.
            - 최소 3개, 보통 4~10개. 확신도(confidence)는 0~1, %.1f 미만이면 아예 넣지 않는다.
            - 이미 붙은 태그는 다시 고르지 않아도 된다 (맞지 않는다고 생각해도 지우지는 못한다).
            - FORMAT · SOURCE: 정보에 드러날 때만 (예능이면 variety, 웹툰 원작이면 based_comic).
              miniseries는 짧게(대략 16화 이하) 끝난 드라마만. 오래 이어지는 예능 · 시사 · 다큐는 아니다.
              시사 · 교양 · 다큐 프로그램은 variety가 아니다.
            - 예능 · 다큐에는 드라마용 소재 태그(romcom, whodunit, murder 등)를 붙이지 않는다. 예능은 FORMAT · MOOD · AUDIENCE 위주.
            - era_80s_90s · era_mid_century는 이야기의 배경 시대다. 만든 연도가 아니다.
            - MOOD: 작품 전체의 느낌. 서로 반대되는 분위기(mood_light와 mood_sad 등)를 함께 고르지 않는다.
            - OCCASION(시기 · 기념일): 그 계절이나 기념일이 이야기의 중심이거나 분위기를 좌우할 때만.
              잠깐 지나가는 장면은 아니다. 크리스마스 영화 = christmas, 눈 덮인 겨울이 배경의 핵심 = winter_snow,
              여름 방학 · 바닷가가 핵심 = summer_beach, 핼러윈 = halloween, 수능 · 졸업 = exam_graduation,
              명절 · 가족이 모이는 날 = holiday_family, 연인의 기념일 데이트에 어울리는 달달한 로맨스 = valentine.
            - AUDIENCE(누구와 볼까):
              watch_family = 아이 · 부모님과 봐도 민망하거나 잔인한 장면이 없고 온 가족이 즐길 수 있을 때만.
              watch_date = 연인과 보기 좋은 로맨스 · 감성 작품. watch_friends = 같이 웃고 떠들기 좋은 코미디 · 예능 · 액션.
              watch_alone = 집중이 필요하거나 무겁고 어두워서 혼자 몰입하기 좋은 작품. 해당 없으면 고르지 않는다.
            - CAUTION(주의): 정보에서 분명할 때만. 청소년관람불가 수준의 폭력 · 성적 장면, 동물이 다치거나 죽는 장면.
            - 한국 예능은 성격에 맞게: 연애 리얼리티 = dating_show, 노래 · 춤 경연과 오디션 = audition, 요리 경연 = cooking_competition.

            태그 목록 (code = 뜻)
            %s""";

    /** 작품 정보 → LLM 입력. 입력이 같으면 다시 묻지 않으려고 이 문자열의 해시를 남긴다 */
    public String prompt(long titleId) {
        return jdbc.queryForObject("""
                select t.type, coalesce(t.title_ko, t.original_title), t.original_title,
                       extract(year from t.release_date)::int, array_to_string(t.origin_countries, ', '),
                       t.runtime_minutes, t.episode_count, t.overview,
                       (select string_agg(g.name_ko, ', ' order by g.sort) from title_genre tg join genre g on g.code = tg.genre_code
                        where tg.title_id = t.id),
                       (select string_agg(name, ', ') from (select k.name from title_keyword_raw k where k.title_id = t.id
                        order by k.name limit 30) k),
                       (select string_agg(tag.code, ', ' order by tag.code) from title_tag tt join tag on tag.id = tt.tag_id
                        where tt.title_id = t.id and tt.source <> 'LLM' and tag.active),
                       s.one_liner, array_to_string(s.pros, ' / '), s.recommend_for, s.not_for, s.consensus
                from title t left join title_review_summary s on s.title_id = t.id
                where t.id = ?
                """, (rs, i) -> {
            StringBuilder b = new StringBuilder();
            line(b, "종류", "TV".equals(rs.getString(1)) ? "드라마 · 시리즈 · 예능" : "영화");
            line(b, "제목", rs.getString(2));
            if (rs.getString(3) != null && !rs.getString(3).equals(rs.getString(2))) {
                line(b, "원제", rs.getString(3));
            }
            line(b, "공개 연도", rs.getObject(4) == null ? null : String.valueOf(rs.getInt(4)));
            line(b, "제작 국가", rs.getString(5));
            line(b, "상영 시간", rs.getObject(6) == null ? null : rs.getInt(6) + "분");
            line(b, "회차", rs.getObject(7) == null ? null : rs.getInt(7) + "화");
            line(b, "장르", rs.getString(9));
            line(b, "줄거리", rs.getString(8));
            line(b, "TMDB 키워드", rs.getString(10));
            line(b, "이미 붙은 태그", rs.getString(11));
            line(b, "리뷰 한줄평", rs.getString(12));
            line(b, "리뷰 장점", rs.getString(13));
            line(b, "추천 대상", rs.getString(14));
            line(b, "비추천 대상", rs.getString(15));
            line(b, "리뷰 여론", rs.getString(16));
            return b.toString();
        }, titleId);
    }

    private static void line(StringBuilder b, String label, String value) {
        if (value != null && !value.isBlank()) {
            b.append(label).append(": ").append(value.strip()).append('\n');
        }
    }

    /** code → 확신도. 목록에 없는 code와 확신도 낮은 태그는 버리고, 같은 code는 높은 쪽만 */
    public Map<String, Double> tag(Dictionary dict, String system, String prompt) {
        TagSuggestions out = llm.generate(new LlmRequest<>(model, system, prompt, TagSuggestions.class,
                schema(dict.codes()), 800L));
        if (out == null || out.tags() == null) {
            throw new LlmException("태그 응답이 비어 있음");
        }
        return clean(out, dict.codes());
    }

    static Map<String, Double> clean(TagSuggestions out, Set<String> codes) {
        return out.tags().stream()
                .filter(t -> t != null && t.code() != null && codes.contains(t.code().strip()))
                .filter(t -> t.confidence() >= MIN_CONFIDENCE && t.confidence() <= 1.0)
                .sorted((a, b) -> Double.compare(b.confidence(), a.confidence()))
                .limit(MAX_TAGS)
                .collect(Collectors.toMap(t -> t.code().strip(), TagSuggestions.Item::confidence, Math::max,
                        LinkedHashMap::new));
    }

    static Map<String, Object> schema(Set<String> codes) {
        Map<String, Object> item = Map.of("type", "object",
                "properties", Map.of("code", Map.of("type", "string", "enum", List.copyOf(codes)),
                        "confidence", Map.of("type", "number")),
                "required", List.of("code", "confidence"), "additionalProperties", false);
        return Map.of("type", "object",
                "properties", Map.of("tags", Map.of("type", "array", "items", item, "minItems", MIN_TAGS, "maxItems", MAX_TAGS)),
                "required", List.of("tags"), "additionalProperties", false);
    }
}
