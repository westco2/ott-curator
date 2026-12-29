package dev.seomyeongin.ott.normalize;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 태그가 붙어도 되는 조건. 종류 · 장르 · 회차 · 제작 국가처럼 확실한 정보와 어긋나는 태그를 지운다.
 * <ul>
 *   <li>LLM은 사전에 꼭 맞는 말이 없으면 가까운 태그로 채운다: 사랑 이야기면 모두 "로맨틱 코미디"(타이타닉), 짧으면 영화도 "미니시리즈",
 *       중국 사극도 "조선". 지시문에 적어도 남아서, 확인할 수 있는 것은 규칙으로 막는다</li>
 *   <li>TMDB 키워드는 소재로 붙은 말이 형식으로 읽힌다: "competition"이 붙은 하이큐!!가 "예능"</li>
 *   <li>모르는 값(null)이면 지우지 않는다. SQL에서 not (모름)은 참이 아니다</li>
 * </ul>
 * 정리 잡(키워드 태그를 다시 만든 뒤)과 LLM 태깅 잡의 끝에서 돈다. 규칙을 바꾸면 다음 실행부터 모든 작품에 적용된다.
 */
public final class TagRules {

    /** condition에 맞지 않는 작품에서 codes를 지운다. llmOnly면 사람이 붙인 TMDB 키워드 태그는 둔다. t = 작품 */
    record Rule(List<String> codes, boolean llmOnly, String condition) {
    }

    private static final String TV = "t.type = 'TV'";
    private static final String KOREAN = "('KR' = any(t.origin_countries) or t.original_language = 'ko')";
    private static final String JAPANESE = "('JP' = any(t.origin_countries) or t.original_language = 'ja')";
    /** 대본 없는 방송. 국내 예능은 TMDB 장르가 아예 없는 것이 많아 "예능 장르가 있다"가 아니라 "드라마 · 애니가 아니다"로 본다 */
    private static final String UNSCRIPTED = TV + " and not " + genre("ANIMATION")
            + " and (" + genre("REALITY") + " or not " + genre("DRAMA") + ")";
    private static final String NO_GENRE_TV = "(" + TV + " and not exists (select 1 from title_genre g where g.title_id = t.id))";
    private static final String FACTUAL = genre("DOCUMENTARY", "REALITY") + " or " + NO_GENRE_TV;

    /** 위에서부터 차례로: 미니시리즈 규칙은 정리된 예능 태그를 본다 */
    static final List<Rule> RULES = List.of(
            any("(" + UNSCRIPTED + ") and (" + genre("REALITY") + " or not " + genre("DOCUMENTARY") + ")", "variety"),
            any(UNSCRIPTED, "audition", "dating_show", "cooking_competition"),
            any(TV + " and t.episode_count <= 20", "miniseries"),
            llm("coalesce(t.season_count, 1) <= 1 and t.episode_count between 3 and 16 and not " + genre("REALITY", "ANIMATION")
                    + " and not " + tag("variety"), "miniseries"),
            // 웃긴 것과 사랑 이야기가 둘 다 확인될 때만. 드라마는 로맨스 장르가 붙은 것이 백 편도 안 되어 다른 태그도 본다
            llm("case when t.type = 'MOVIE' then " + genre("COMEDY") + " and " + genre("ROMANCE")
                    + " else (" + genre("COMEDY") + " or " + tag("mood_funny", "mood_light") + ") and (" + genre("ROMANCE")
                    + " or " + tag("mood_romantic", "watch_date", "valentine", "first_love", "love_triangle", "slow_burn",
                            "enemies_lovers", "contract_relationship") + ") end", "romcom"),
            any("t.runtime_minutes <= case when t.type = 'MOVIE' then 60 else 20 end", "short_film"),
            any(genre("ANIMATION") + " and " + JAPANESE, "anime"),
            any(genre("ANIMATION") + " and t.release_date >= '1995-01-01'", "cg_animation"),   // 첫 3D 장편이 1995년
            any(genre("ANIMATION"), "adult_animation"),
            llm("not " + genre("FAMILY") + " and not " + JAPANESE + " and not " + tag("for_kids"), "adult_animation"),
            any(FACTUAL, "docu_nature", "docu_sports"),
            any(FACTUAL + " or (" + genre("MUSIC") + " and not " + genre("DRAMA", "ANIMATION") + ")", "docu_music"),   // 공연 실황
            llm("not " + genre("DOCUMENTARY"), "found_footage"),                               // 진짜 다큐에 "페이크 다큐"
            any(genre("DOCUMENTARY") + " or not " + genre("DRAMA", "COMEDY", "ANIMATION"), "behind_scenes"),   // 영화 만드는 이야기
            any("not " + genre("DRAMA"), "standup"),                                           // 코미디언이 나오는 드라마
            any(TV, "sitcom", "web_series"),
            llm("t.release_date < '1970-01-01'", "black_white"),
            llm(KOREAN, "joseon"));

    private TagRules() {
    }

    /** 규칙에 어긋나는 태그를 지우는 SQL. 문장은 ";\n"으로 나눈다 */
    public static String sql() {
        return RULES.stream().map(r -> """
                delete from title_tag tt using tag, title t
                where tag.id = tt.tag_id and t.id = tt.title_id and tag.code in (%s)%s
                  and not (%s)""".formatted(quoted(r.codes()), r.llmOnly() ? " and tt.source = 'LLM'" : "", r.condition()))
                .collect(Collectors.joining(";\n"));
    }

    private static Rule any(String condition, String... codes) {
        return new Rule(List.of(codes), false, condition);
    }

    private static Rule llm(String condition, String... codes) {
        return new Rule(List.of(codes), true, condition);
    }

    private static String genre(String... codes) {
        return "exists (select 1 from title_genre g where g.title_id = t.id and g.genre_code in (" + quoted(Arrays.asList(codes)) + "))";
    }

    private static String tag(String... codes) {
        return "exists (select 1 from title_tag x join tag y on y.id = x.tag_id where x.title_id = t.id and y.code in ("
                + quoted(Arrays.asList(codes)) + "))";
    }

    private static String quoted(List<String> codes) {
        return codes.stream().map(c -> "'" + c + "'").collect(Collectors.joining(", "));
    }
}
