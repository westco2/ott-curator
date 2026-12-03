package dev.seomyeongin.ott.me;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.embed.Vectors;

/**
 * Step 5 취향 추천 (설계 6장). 입력은 ❤️ · 🚫 · 봤어요뿐이다.
 * <ol>
 *   <li>❤️ 작품마다 임베딩이 가까운 작품 {@value #NEIGHBORS}편을 모은다. 최근 ❤️일수록 가중치가 크다(반감기 120일, 최소 0.4).
 *       취향이 여러 갈래(공포 + 로맨틱 코미디)여도 평균 하나로 뭉개지지 않게, ❤️ 작품별로 따로 찾는다.</li>
 *   <li>점수 = 0.55·관련도(가장 가까운 ❤️와의 유사도 × 가중치) + 0.2·취향 프로필 유사도 + 0.15·품질점수 + 0.1·신선도
 *       − 🚫와 아주 비슷하면 감점.</li>
 *   <li>다양성: MMR(λ={@value #MMR_LAMBDA})로 비슷한 작품이 연달아 나오지 않게 고른다.</li>
 *   <li>이유: 가장 가까운 ❤️ 작품과 둘이 함께 가진 태그.</li>
 * </ol>
 * 사람마다 따로 계산한다. 이미 ❤️ · 🚫 · 봤어요 · 보고 싶어요 표시한 작품은 뺀다 ("새로 찾기" 줄이라서. 본 작품은 "다시 볼까요?" 줄에 따로 나온다).
 * 구독 OTT를 정했으면 그 OTT 작품만.
 */
@Service
public class TasteRecommender {

    public static final int MIN_LIKES = 3;
    static final int MAX_LIKES = 30;
    static final int NEIGHBORS = 150;
    static final int RERANK_POOL = 120;
    static final double MMR_LAMBDA = 0.8;
    static final double HALF_LIFE_DAYS = 120;

    public record Pick(TitleCard title, long becauseId, String becauseTitle, List<String> sharedTags, double score) {
    }

    /** byLike: ❤️ 작품 id → 그 작품과 가까운 작품 (추천 대상만, 유사도 순) */
    public record Result(boolean coldStart, int likeCount, List<Pick> picks, Map<Long, List<Long>> byLike,
            Map<Long, String> likeTitles) {
    }

    record Liked(long id, String title, float[] vector, double weight) {
    }

    record Candidate(long id, double relevance, long because, double profileSim, double quality, double fresh,
            double dislikeSim) {
        double score() {
            return 0.55 * relevance + 0.2 * profileSim + 0.15 * quality + 0.1 * fresh
                    - 0.5 * Math.max(0, dislikeSim - 0.6);
        }
    }

    private final JdbcClient jdbc;
    private final TitleQueryRepository titles;
    private final Subscriptions subscriptions;
    private final Clock clock;
    /** 사람마다 마지막 결과 (상태 키가 같으면 그대로) */
    private final Map<Long, Map.Entry<String, Result>> cache = new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    public TasteRecommender(JdbcClient jdbc, TitleQueryRepository titles, Subscriptions subscriptions) {
        this(jdbc, titles, subscriptions, Clock.systemUTC());
    }

    TasteRecommender(JdbcClient jdbc, TitleQueryRepository titles, Subscriptions subscriptions, Clock clock) {
        this.jdbc = jdbc;
        this.titles = titles;
        this.subscriptions = subscriptions;
        this.clock = clock;
    }

    /** 표시 · 구독 · 임베딩이 그대로면 지난 결과를 그대로 쓴다 (❤️ 30편 기준 계산에 1초 안팎) */
    public Result recommend(long userId, int limit) {
        String key = stateKey(userId) + "|" + limit;
        Map.Entry<String, Result> hit = cache.get(userId);
        if (hit != null && hit.getKey().equals(key)) {
            return hit.getValue();
        }
        Result r = compute(userId, limit);
        cache.put(userId, Map.entry(key, r));
        return r;
    }

    private String stateKey(long userId) {
        return jdbc.sql("""
                select concat_ws('/',
                    (select count(*) || ':' || coalesce(max(created_at)::text, '') from user_reaction where user_id = :user),
                    (select count(*) || ':' || coalesce(max(watched_at)::text, '') from user_watched where user_id = :user),
                    (select count(*) || ':' || coalesce(max(created_at)::text, '') from user_watchlist where user_id = :user),
                    (select count(*) || ':' || coalesce(max(created_at)::text, '') from user_subscription where user_id = :user),
                    (select count(*) || ':' || coalesce(max(updated_at)::text, '') from title_embedding),
                    current_date)
                """).param("user", userId).query(String.class).single();
    }

    Result compute(long userId, int limit) {
        List<Liked> likes = liked(userId);
        int likeCount = jdbc.sql("select count(*) from user_reaction where user_id = ? and reaction = 'LIKE'").param(userId)
                .query(Integer.class).single();
        Map<Long, String> likeTitles = likes.stream().collect(Collectors.toMap(Liked::id, Liked::title, (a, b) -> a, LinkedHashMap::new));
        if (likes.size() < MIN_LIKES) {
            return new Result(true, likeCount, List.of(), Map.of(), likeTitles);
        }

        // 1) ❤️ 작품별 가까운 작품
        Map<Long, Liked> likeById = likes.stream().collect(Collectors.toMap(Liked::id, l -> l));
        Map<Long, Map<Long, Double>> neighbors = new LinkedHashMap<>();
        jdbc.sql("""
                select l.title_id as because, n.title_id, n.sim
                from title_embedding l
                cross join lateral (
                    select e.title_id, 1 - (e.embedding <=> l.embedding) as sim
                    from title_embedding e where e.title_id <> l.title_id
                    order by e.embedding <=> l.embedding limit :k
                ) n
                where l.title_id in (:liked)
                """).param("k", NEIGHBORS).param("liked", List.copyOf(likeById.keySet()))
                .query((rs, i) -> neighbors.computeIfAbsent(rs.getLong(1), x -> new LinkedHashMap<>())
                        .put(rs.getLong(2), rs.getDouble(3)))
                .list();

        Map<Long, double[]> best = new HashMap<>();   // 후보 → {관련도, because}
        neighbors.forEach((because, sims) -> sims.forEach((id, sim) -> {
            double rel = sim * likeById.get(because).weight();
            double[] cur = best.get(id);
            if (cur == null || rel > cur[0]) best.put(id, new double[] { rel, because });
        }));
        if (best.isEmpty()) {
            return new Result(false, likeCount, List.of(), Map.of(), likeTitles);
        }

        // 2) 추천 대상만 남기고 프로필 · 품질 · 신선도 · 🚫 유사도
        float[] profile = profile(likes);
        List<Long> dislikes = jdbc.sql("""
                select r.title_id from user_reaction r join title_embedding e on e.title_id = r.title_id
                where r.user_id = ? and r.reaction = 'DISLIKE' order by r.created_at desc limit 30
                """).param(userId).query(Long.class).list();
        LocalDate today = LocalDate.now(clock);
        Map<Long, Candidate> candidates = new HashMap<>();
        jdbc.sql("""
                select t.id, t.release_date, coalesce(q.quality_score, 0.3) as quality,
                       1 - (e.embedding <=> cast(:profile as vector)) as psim,
                       %s as dsim
                from title t
                join title_embedding e on e.title_id = t.id
                left join title_quality q on q.title_id = t.id
                where t.id in (:ids) and %s
                """.formatted(
                        dislikes.isEmpty() ? "0.0"
                                : "(select max(1 - (e.embedding <=> d.embedding)) from title_embedding d where d.title_id in (:dislikes))",
                        eligible("t", userId)))
                .params(dislikes.isEmpty()
                        ? Map.of("profile", Vectors.literal(profile), "ids", List.copyOf(best.keySet()))
                        : Map.of("profile", Vectors.literal(profile), "ids", List.copyOf(best.keySet()), "dislikes", dislikes))
                .query((rs, i) -> {
                    long id = rs.getLong("id");
                    double[] b = best.get(id);
                    LocalDate released = rs.getObject("release_date", LocalDate.class);
                    return candidates.put(id, new Candidate(id, b[0], (long) b[1], rs.getDouble("psim"),
                            rs.getDouble("quality"), freshness(released, today), rs.getDouble("dsim")));
                }).list();

        // ❤️ 작품별 줄 ("‘기생충’을 좋아하셔서")용: 추천 대상만, 유사도 순
        Map<Long, List<Long>> byLike = new LinkedHashMap<>();
        neighbors.forEach((because, sims) -> byLike.put(because, sims.entrySet().stream()
                .filter(e -> candidates.containsKey(e.getKey()))
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey).limit(40).toList()));

        // 3) 점수 상위 → MMR로 다양하게
        List<Candidate> pool = candidates.values().stream()
                .sorted(Comparator.comparingDouble(Candidate::score).reversed()).limit(RERANK_POOL).toList();
        List<Candidate> chosen = mmr(pool, vectors(pool.stream().map(Candidate::id).toList()), limit);

        // 4) 카드 + 이유
        List<Long> ids = chosen.stream().map(Candidate::id).toList();
        Map<Long, TitleCard> cards = new HashMap<>();
        if (!ids.isEmpty()) {
            titles.cards("t.id in (:ids)", "t.id", Map.of("ids", ids), ids.size(), 0).forEach(c -> cards.put(c.id(), c));
        }
        Map<Long, List<String>> shared = sharedTags(chosen);
        List<Pick> picks = chosen.stream().filter(c -> cards.containsKey(c.id()))
                .map(c -> new Pick(cards.get(c.id()), c.because(), likeTitles.get(c.because()),
                        shared.getOrDefault(c.id(), List.of()), Math.round(c.score() * 1000) / 1000.0))
                .toList();
        return new Result(false, likeCount, picks, byLike, likeTitles);
    }

    /** 추천 대상: 포스터 · 상세가 있고, 표가 30개 이상, 아직 아무 표시도 안 했고, 구독 OTT에 있는 작품 */
    String eligible(String t, long userId) {
        return """
                %1$s.poster_path is not null and %1$s.detail_fetched_at is not null
                and exists (select 1 from rating_raw r where r.title_id = %1$s.id and r.vote_count >= 30)
                and not exists (select 1 from user_reaction x where x.title_id = %1$s.id and x.user_id = %3$d)
                and not exists (select 1 from user_watched x where x.title_id = %1$s.id and x.user_id = %3$d)
                and not exists (select 1 from user_watchlist x where x.title_id = %1$s.id and x.user_id = %3$d)
                and %2$s""".formatted(t, subscriptions.sqlFilter(t, userId), userId);
    }

    private List<Liked> liked(long userId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        return jdbc.sql("""
                select r.title_id, coalesce(t.title_ko, t.original_title) as name, r.created_at, e.embedding::text as v
                from user_reaction r join title t on t.id = r.title_id
                join title_embedding e on e.title_id = r.title_id
                where r.user_id = :user and r.reaction = 'LIKE' order by r.created_at desc limit :max
                """).param("user", userId).param("max", MAX_LIKES).query((rs, i) -> {
            double days = Math.max(0, Duration.between(rs.getObject("created_at", OffsetDateTime.class), now).toHours() / 24.0);
            double weight = Math.max(0.4, Math.pow(0.5, days / HALF_LIFE_DAYS));
            return new Liked(rs.getLong(1), rs.getString(2), Vectors.parse(rs.getString("v")), weight);
        }).list();
    }

    /** 취향 프로필 = ❤️ 가중 평균 (🚫는 추천 점수에서 따로 감점하므로 여기선 빼지 않는다) */
    static float[] profile(List<Liked> likes) {
        return Vectors.weightedSum(likes.stream().map(Liked::vector).toList(), likes.stream().map(Liked::weight).toList());
    }

    /** 공개 2년 안 = 1, 12년 이상 = 0 */
    static double freshness(LocalDate released, LocalDate today) {
        if (released == null) return 0;
        double years = Duration.between(released.atStartOfDay(), today.atStartOfDay()).toDays() / 365.0;
        return Math.max(0, Math.min(1, 1 - (years - 2) / 10));
    }

    private Map<Long, float[]> vectors(List<Long> ids) {
        Map<Long, float[]> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        jdbc.sql("select title_id, embedding::text from title_embedding where title_id in (:ids)").param("ids", ids)
                .query((rs, i) -> out.put(rs.getLong(1), Vectors.parse(rs.getString(2)))).list();
        return out;
    }

    /** MMR: λ·점수 − (1−λ)·이미 고른 작품과의 최대 유사도 가 가장 큰 작품을 하나씩 */
    static List<Candidate> mmr(List<Candidate> pool, Map<Long, float[]> vectors, int limit) {
        List<Candidate> rest = new ArrayList<>(pool);
        List<Candidate> chosen = new ArrayList<>();
        while (chosen.size() < limit && !rest.isEmpty()) {
            Candidate bestC = null;
            double bestV = Double.NEGATIVE_INFINITY;
            for (Candidate c : rest) {
                double maxSim = 0;
                float[] v = vectors.get(c.id());
                for (Candidate s : chosen) {
                    float[] w = vectors.get(s.id());
                    if (v != null && w != null) maxSim = Math.max(maxSim, Vectors.dot(v, w));
                }
                double value = MMR_LAMBDA * c.score() - (1 - MMR_LAMBDA) * maxSim;
                if (value > bestV) {
                    bestV = value;
                    bestC = c;
                }
            }
            chosen.add(bestC);
            rest.remove(bestC);
        }
        return chosen;
    }

    /** 추천 작품과 그 이유가 된 ❤️ 작품이 함께 가진 태그 (드문 태그 먼저, 최대 2개) */
    private Map<Long, List<String>> sharedTags(List<Candidate> chosen) {
        Map<Long, List<String>> out = new HashMap<>();
        if (chosen.isEmpty()) return out;
        jdbc.sql("""
                select p.id, tag.name_ko
                from unnest(cast(:ids as bigint[]), cast(:becauses as bigint[])) as p(id, because)
                join title_tag a on a.title_id = p.id
                join title_tag b on b.title_id = p.because and b.tag_id = a.tag_id
                join tag on tag.id = a.tag_id
                join lateral (select count(*) as n from title_tag c where c.tag_id = a.tag_id) f on true
                group by p.id, tag.name_ko, f.n
                order by p.id, f.n
                """).param("ids", chosen.stream().map(Candidate::id).toArray(Long[]::new))
                .param("becauses", chosen.stream().map(Candidate::because).toArray(Long[]::new))
                .query((rs, i) -> {
                    List<String> tags = out.computeIfAbsent(rs.getLong(1), x -> new ArrayList<>());
                    if (tags.size() < 2) tags.add(rs.getString(2));
                    return null;
                }).list();
        return out;
    }

    /** 처음 쓸 때 고를 작품: 많이 알려진 작품을 장르 · 한국/해외가 고르게 섞이게 */
    public List<TitleCard> starter(long userId, int limit) {
        List<Long> ids = jdbc.sql("""
                select id from (
                    select t.id, t.tmdb_popularity,
                           row_number() over (partition by ('KR' = any(t.origin_countries)), t.type,
                               (select tg.genre_code from title_genre tg join genre g on g.code = tg.genre_code
                                where tg.title_id = t.id order by g.sort limit 1)
                               order by t.tmdb_popularity desc nulls last) as rn
                    from title t
                    where t.poster_path is not null and t.detail_fetched_at is not null
                      and exists (select 1 from rating_raw r where r.title_id = t.id
                                  and ((r.source = 'TMDB' and r.vote_count >= 1500) or (r.source = 'IMDB' and r.vote_count >= 30000)))
                      and not exists (select 1 from user_reaction x where x.title_id = t.id and x.user_id = :user)
                ) x where rn <= 2
                order by tmdb_popularity desc nulls last, id limit :limit
                """).param("user", userId).param("limit", limit).query(Long.class).list();
        if (ids.isEmpty()) return List.of();
        Map<Long, TitleCard> cards = new HashMap<>();
        titles.cards("t.id in (:ids)", "t.id", Map.of("ids", ids), ids.size(), 0).forEach(c -> cards.put(c.id(), c));
        return ids.stream().map(cards::get).filter(java.util.Objects::nonNull).toList();
    }

    static Set<Long> idsOf(List<Pick> picks) {
        return picks.stream().map(p -> p.title().id()).collect(Collectors.toSet());
    }
}
