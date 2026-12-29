package dev.seomyeongin.ott.recommend;

import java.time.Year;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.me.Subscriptions;
import dev.seomyeongin.ott.review.LlmRequest;
import dev.seomyeongin.ott.review.OllamaLlm;

/**
 * 채팅 추천. 모델이 작품을 기억에서 지어내지 않도록 세 단계로 나눈다.
 * <ol>
 *   <li>대화 → 조건 (로컬 모델, 코드는 DB 목록으로 제한)</li>
 *   <li>조건 → 후보 (SQL: 장르 · 태그 · OTT · 연도 · 나라 · 비슷한 작품 · ❤️ 취향 · 품질점수)</li>
 *   <li>후보 → 고르고 이유 쓰기 (로컬 모델, 후보 id 안에서만)</li>
 * </ol>
 */
@Service
public class RecommendService {

    public record Message(String role, String content) {
    }

    public record Item(TitleCard title, String reason) {
    }

    public record Answer(String reply, RecommendCriteria criteria, List<Item> items) {
    }

    static final int CANDIDATES = 30;
    private static final Logger log = LoggerFactory.getLogger(RecommendService.class);

    private final JdbcClient jdbc;
    private final TitleQueryRepository titles;
    private final OllamaLlm llm;
    static final String OFF_TOPIC_REPLY = "저는 볼 작품을 찾는 것만 도와드릴 수 있어요. "
            + "예: \"넷플릭스에 있는 잔잔한 영화\", \"주말에 몰아볼 스릴러 드라마\"처럼 말해 주세요.";

    private final String model;
    private final Subscriptions subscriptions;

    public RecommendService(JdbcClient jdbc, TitleQueryRepository titles, OllamaLlm llm, Subscriptions subscriptions,
            @Value("${ott.llm.chat-model:gemma4:26b}") String model) {
        this.subscriptions = subscriptions;
        this.jdbc = jdbc;
        this.titles = titles;
        this.llm = llm;
        this.model = model;
    }

    public Answer chat(List<Message> messages, List<Long> shownIds, long userId) {
        RecommendPrompts.Dictionary dict = dictionary();
        RecommendCriteria criteria = llm.generate(new LlmRequest<>(model, RecommendPrompts.criteriaSystem(dict),
                transcript(messages) + "\n\n현재 연도: " + Year.now().getValue(), RecommendCriteria.class,
                RecommendPrompts.criteriaSchema(dict), 600));
        log.info("추천 조건: {}", criteria);
        if (criteria.offTopic()) {
            // 작품 찾기와 관계없는 말: 검색 · 두 번째 모델 호출 없이 정해진 답 (억지 추천 · 엉뚱한 답을 막는다)
            return new Answer(OFF_TOPIC_REPLY, RecommendCriteria.none(), List.of());
        }

        List<Long> candidateIds = candidates(criteria, shownIds == null ? List.of() : shownIds, userId);
        if (candidateIds.isEmpty()) {
            return new Answer("조건에 맞는 작품을 찾지 못했어요. 조건을 조금 넓혀서 다시 말씀해 주세요.", criteria, List.of());
        }
        Map<Long, TitleCard> cards = titles.cards("t.id in (:ids)", "t.id", Map.of("ids", candidateIds),
                candidateIds.size(), 0).stream().collect(Collectors.toMap(TitleCard::id, Function.identity()));

        RecommendPicks picks = llm.generate(new LlmRequest<>(model, RecommendPrompts.PICK_SYSTEM,
                "대화:\n" + transcript(messages) + "\n\n이해한 조건: " + criteria.summary() + "\n\n후보:\n"
                        + describe(candidateIds, cards),
                RecommendPicks.class, RecommendPrompts.pickSchema(candidateIds), 1500));

        Set<Long> seen = new LinkedHashSet<>();
        List<Item> items = picks.picks().stream()
                .filter(p -> cards.containsKey(p.id()) && seen.add(p.id()))
                .map(p -> new Item(cards.get(p.id()), p.reason())).toList();
        return new Answer(picks.reply(), criteria, items);
    }

    /** 최근 10개 말만, 한 말은 500자까지 */
    static String transcript(List<Message> messages) {
        List<Message> recent = messages.subList(Math.max(0, messages.size() - 10), messages.size());
        return recent.stream().map(m -> ("assistant".equals(m.role()) ? "추천: " : "사용자: ")
                + (m.content().length() > 500 ? m.content().substring(0, 500) : m.content()))
                .collect(Collectors.joining("\n"));
    }

    RecommendPrompts.Dictionary dictionary() {
        return new RecommendPrompts.Dictionary(
                jdbc.sql("select code, name_ko from genre order by sort")
                        .query((rs, i) -> new String[] { rs.getString(1), rs.getString(2) }).list(),
                jdbc.sql("select code, name_ko, category from tag where active order by category, code")
                        .query((rs, i) -> new String[] { rs.getString(1), rs.getString(2), rs.getString(3) }).list(),
                jdbc.sql("select id, name from provider where enabled order by display_priority")
                        .query((rs, i) -> new Object[] { rs.getInt(1), rs.getString(2) }).list());
    }

    /**
     * 후보 점수 = 장르 2 + 태그 3 + 줄거리 낱말 2 + 비슷한 작품과 겹침 1.5 + ❤️ 작품과 겹치는 태그 0.5(최대 4) + 품질점수 4.
     * OTT를 말하지 않았으면 구독 OTT 안에서. 이미 ❤️/🚫 · 봤어요를 표시했거나 방금 보여준 작품, 표가 너무 적은 작품은 뺀다.
     * 장르를 말했으면 그 장르가 하나는 있어야 하고, 무엇이든 조건을 말했으면 하나는 맞아야 한다.
     */
    List<Long> candidates(RecommendCriteria c, List<Long> shownIds, long userId) {
        Map<String, Object> p = new HashMap<>();
        p.put("user", userId);
        List<String> where = new ArrayList<>(List.of(
                "t.detail_fetched_at is not null", "t.poster_path is not null",
                "not exists (select 1 from user_reaction ur where ur.title_id = t.id and ur.user_id = :user)",
                "not exists (select 1 from user_watched uw where uw.title_id = t.id and uw.user_id = :user)",
                "exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >= 30)"));
        if (!"ANY".equals(c.type())) {
            where.add("t.type = :type");
            p.put("type", c.type());
        }
        if (!c.providers().isEmpty()) {
            where.add("exists (select 1 from title_ott tp where tp.title_id = t.id and tp.provider_id in (:providers))");
            p.put("providers", c.providers());
        } else {
            where.add(subscriptions.sqlFilter("t", userId));   // OTT를 말하지 않았으면 내 구독 OTT 안에서 (구독 설정이 없으면 전체)
        }
        if (c.yearFrom() > 1900) {
            where.add("t.release_date >= make_date(:yearFrom, 1, 1)");
            p.put("yearFrom", c.yearFrom());
        }
        if (c.yearTo() > 1900) {
            where.add("t.release_date <= make_date(:yearTo, 12, 31)");
            p.put("yearTo", c.yearTo());
        }
        List<String> countries = c.countries().stream().map(String::toUpperCase).filter(s -> s.matches("[A-Z]{2}")).toList();
        if (!countries.isEmpty()) {
            where.add("exists (select 1 from unnest(t.origin_countries) oc where oc in (:countries))");
            p.put("countries", countries);
        }

        // 비슷한 작품: 제목으로 찾아 장르 · 태그 · 감독을 모으고, 그 작품 자체는 뺀다
        List<Long> similar = c.similarTo().stream().limit(3)
                .flatMap(name -> titles.searchByTitle(name, 1).stream()).map(TitleCard::id).distinct().toList();
        List<Long> exclude = new ArrayList<>(shownIds);
        exclude.addAll(similar);
        if (!exclude.isEmpty()) {
            where.add("t.id not in (:exclude)");
            p.put("exclude", exclude);
        }

        String genre = "0", tag = "0", keyword = "0", sim = "0";
        if (!c.genres().isEmpty()) {
            genre = "(select count(*) from title_genre g where g.title_id = t.id and g.genre_code in (:genres))";
            p.put("genres", c.genres());
        }
        if (!c.tags().isEmpty()) {
            tag = "(select count(distinct tag.code) from title_tag tt join tag on tag.id = tt.tag_id "
                    + "where tt.title_id = t.id and tag.code in (:tags))";
            p.put("tags", c.tags());
        }
        if (!c.keywords().isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < c.keywords().size(); i++) {
                parts.add("(case when t.overview ilike :kw" + i + " then 1 else 0 end)");
                p.put("kw" + i, "%" + c.keywords().get(i).replace("%", "").replace("_", "") + "%");
            }
            keyword = "(" + String.join(" + ", parts) + ")";
        }
        if (!similar.isEmpty()) {
            sim = """
                    ((select count(*) from title_genre g where g.title_id = t.id and g.genre_code in
                        (select genre_code from title_genre where title_id in (:similar)))
                     + (select count(*) from title_tag tt where tt.title_id = t.id and tt.tag_id in
                        (select tag_id from title_tag where title_id in (:similar)))
                     + 2 * (select count(*) from title_credit tc where tc.title_id = t.id and tc.role <> 'CAST'
                        and tc.person_id in (select person_id from title_credit where title_id in (:similar) and role <> 'CAST')))""";
            p.put("similar", similar);
        }
        String liked = """
                least(4, (select count(*) from title_tag tt where tt.title_id = t.id and tt.tag_id in
                    (select x.tag_id from title_tag x join user_reaction ur on ur.title_id = x.title_id and ur.user_id = :user
                     where ur.reaction = 'LIKE')))""";

        List<String> gate = new ArrayList<>();
        if (!c.genres().isEmpty()) {
            gate.add("genre_hits > 0");
        }
        if (!c.tags().isEmpty() || !c.keywords().isEmpty() || !similar.isEmpty()) {
            gate.add("(genre_hits + tag_hits + keyword_hits + sim_hits) > 0");
        }
        String sql = """
                select id from (
                    select t.id, t.tmdb_popularity,
                           %s as genre_hits, %s as tag_hits, %s as keyword_hits, %s as sim_hits, %s as liked_hits,
                           coalesce(q.quality_score, 0.4) as quality
                    from title t left join title_quality q on q.title_id = t.id
                    where %s
                ) x
                where %s
                order by 2 * genre_hits + 3 * tag_hits + 2 * keyword_hits + 1.5 * sim_hits + 0.5 * liked_hits + 4 * quality desc,
                         tmdb_popularity desc nulls last, id
                limit %d
                """.formatted(genre, tag, keyword, sim, liked, String.join(" and ", where),
                gate.isEmpty() ? "true" : String.join(" and ", gate), CANDIDATES);
        return jdbc.sql(sql).params(p).query(Long.class).list();
    }

    /** 고르는 모델에게 줄 후보 설명 (태그 · 평점 · 리뷰 요약 · 줄거리 앞부분) */
    private String describe(List<Long> ids, Map<Long, TitleCard> cards) {
        Map<Long, String> extra = new HashMap<>();
        jdbc.sql("""
                select t.id, left(regexp_replace(coalesce(t.overview, ''), '\\s+', ' ', 'g'), 140) as overview,
                       (select string_agg(distinct tag.name_ko, ', ') from title_tag tt join tag on tag.id = tt.tag_id
                        where tt.title_id = t.id) as tags,
                       array_to_string(t.origin_countries, ',') as countries,
                       s.one_liner, array_to_string(s.pros, ' / ') as pros, s.review_count,
                       (select string_agg(distinct a.ceremony, ', ') from title_award a
                        where a.title_id = t.id and a.result = 'WON' and a.ceremony is not null) as awards
                from title t left join title_review_summary s on s.title_id = t.id
                where t.id in (:ids)
                """).param("ids", ids).query((rs, i) -> {
            StringBuilder sb = new StringBuilder();
            sb.append(" | 나라: ").append(rs.getString("countries"));
            if (rs.getString("tags") != null) sb.append(" | 태그: ").append(rs.getString("tags"));
            if (rs.getString("awards") != null) sb.append(" | 수상: ").append(rs.getString("awards"));
            if (rs.getString("one_liner") != null) sb.append(" | 한줄평: ").append(rs.getString("one_liner"));
            if (rs.getString("pros") != null && !rs.getString("pros").isBlank()) sb.append(" | 리뷰 장점: ").append(rs.getString("pros"));
            sb.append(" | 줄거리: ").append(rs.getString("overview"));
            return extra.put(rs.getLong("id"), sb.toString());
        }).list();
        StringBuilder out = new StringBuilder();
        for (Long id : ids) {
            TitleCard t = cards.get(id);
            if (t == null) continue;
            out.append("[").append(id).append("] ").append(t.titleKo() != null ? t.titleKo() : t.originalTitle())
                    .append(" (").append("MOVIE".equals(t.type()) ? "영화" : "드라마")
                    .append(t.releaseDate() != null ? ", " + t.releaseDate().getYear() : "").append(")")
                    .append(" | 장르: ").append(String.join(", ", t.genres()))
                    .append(t.tmdbScore() != null ? " | TMDB " + t.tmdbScore() : "")
                    .append(t.imdbScore() != null ? " | IMDb " + t.imdbScore() : "")
                    .append(t.qualityPct() != null ? " | 상위 " + Math.max(1, Math.round((1 - t.qualityPct()) * 100)) + "%" : "")
                    .append(extra.getOrDefault(id, "")).append('\n');
        }
        return out.toString();
    }
}
