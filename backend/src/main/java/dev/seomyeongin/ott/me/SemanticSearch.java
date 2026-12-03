package dev.seomyeongin.ott.me;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.embed.Embedder;
import dev.seomyeongin.ott.embed.Vectors;

/**
 * Step 4.5 뜻으로 찾는 검색: "비 오는 날 잔잔한 한국 영화", "송강호 나오는 블랙코미디"처럼 문장으로 찾는다.
 * <ol>
 *   <li>검색어에 작품 제목이 있으면("기생충 같은 영화") 그 작품 임베딩을 반 섞는다</li>
 *   <li>검색어 임베딩과 가장 가까운 작품 {@value #POOL}편 + 검색어에 나온 사람이 참여한 작품을 후보로</li>
 *   <li>점수 = 유사도 + 0.08·품질 + 조건 보너스(종류 0.05 · 나라 0.06 · 장르 0.04/개 · 태그 0.05/개 · 사람 0.2)</li>
 * </ol>
 * 조건은 거르지 않고 점수만 더한다 (규칙으로 뽑은 조건이 틀려도 결과가 비지 않게).
 */
@Service
public class SemanticSearch {

    public record Hit(TitleCard title, double similarity) {
    }

    static final int POOL = 300;

    private final JdbcClient jdbc;
    private final Embedder embedder;
    private final TitleQueryRepository titles;
    private final Subscriptions subscriptions;
    private final QueryHints hints;

    public SemanticSearch(JdbcClient jdbc, Embedder embedder, TitleQueryRepository titles, Subscriptions subscriptions,
            QueryHints hints) {
        this.jdbc = jdbc;
        this.embedder = embedder;
        this.titles = titles;
        this.subscriptions = subscriptions;
        this.hints = hints;
    }

    /** userId: 관심 없음 표시와 구독 OTT를 볼 사람 (로그인 안 했으면 CurrentUser.ANONYMOUS) */
    public List<Hit> search(String query, int limit, boolean mineOnly, long userId) {
        return search(embedder.embedQuery(query), hints.parse(query), limit, mineOnly, userId);
    }

    List<Hit> search(float[] queryVector, QueryHints.Hints h, int limit, boolean mineOnly, long userId) {
        Map<String, Object> p = new HashMap<>();
        p.put("user", userId);
        String self = "true";
        if (h.likeTitle() != null) {
            // "기생충 같은 영화": 검색어와 그 작품 임베딩을 반씩 섞고, 그 작품 자체는 뺀다
            float[] like = jdbc.sql("select embedding::text from title_embedding where title_id = ?").param(h.likeTitle())
                    .query((rs, i) -> Vectors.parse(rs.getString(1))).optional().orElse(null);
            if (like != null) {
                queryVector = Vectors.weightedSum(List.of(queryVector, like), List.of(0.5, 0.5));
                self = "t.id <> :self";
                p.put("self", h.likeTitle());
            }
        }
        p.put("q", Vectors.literal(queryVector));
        p.put("pool", POOL);
        p.put("limit", limit);
        String type = "0", country = "0", genre = "0", tag = "0", person = "0", personPool = "";
        if (h.type() != null) {
            type = "(t.type = :type)::int";
            p.put("type", h.type());
        }
        if (!h.countries().isEmpty()) {
            country = "(t.origin_countries && cast(:countries as text[]))::int";
            p.put("countries", h.countries().toArray(String[]::new));
        }
        if (!h.genres().isEmpty()) {
            genre = "least(2, (select count(*) from title_genre g where g.title_id = t.id and g.genre_code in (:genres)))";
            p.put("genres", h.genres());
        }
        if (!h.tags().isEmpty()) {
            tag = "least(2, (select count(distinct tt.tag_id) from title_tag tt where tt.title_id = t.id and tt.tag_id in (:tags)))";
            p.put("tags", h.tags());
        }
        if (!h.persons().isEmpty()) {
            person = "exists (select 1 from title_credit c where c.title_id = t.id and c.person_id in (:persons))::int";
            personPool = "union select c.title_id from title_credit c where c.person_id in (:persons)";
            p.put("persons", h.persons());
        }
        Map<Long, Double> similarity = new LinkedHashMap<>();
        jdbc.sql("""
                with pool as (
                    (select e.title_id from title_embedding e order by e.embedding <=> cast(:q as vector) limit :pool)
                    %s
                )
                select t.id, 1 - (e.embedding <=> cast(:q as vector)) as sim,
                       1 - (e.embedding <=> cast(:q as vector)) + 0.08 * coalesce(q.quality_score, 0.3)
                         + 0.05 * %s + 0.06 * %s + 0.04 * %s + 0.05 * %s + 0.2 * %s as score
                from pool
                join title t on t.id = pool.title_id
                join title_embedding e on e.title_id = t.id
                left join title_quality q on q.title_id = t.id
                where t.poster_path is not null and %s and %s
                  and not exists (select 1 from user_reaction ur where ur.title_id = t.id and ur.user_id = :user and ur.reaction = 'DISLIKE')
                order by score desc, t.id
                limit :limit
                """.formatted(personPool, type, country, genre, tag, person,
                        mineOnly ? subscriptions.sqlFilter("t", userId) : "true", self))
                .params(p)
                .query((rs, i) -> similarity.put(rs.getLong(1), rs.getDouble(2))).list();
        if (similarity.isEmpty()) {
            return List.of();
        }
        Map<Long, TitleCard> cards = new HashMap<>();
        titles.cards("t.id in (:ids)", "t.id", Map.of("ids", new ArrayList<>(similarity.keySet())), similarity.size(), 0)
                .forEach(c -> cards.put(c.id(), c));
        return similarity.keySet().stream().filter(cards::containsKey)
                .map(id -> new Hit(cards.get(id), Math.round(similarity.get(id) * 1000) / 1000.0)).toList();
    }
}
