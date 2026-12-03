package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;

/** 홈 맨 위 대표 작품과 상세 페이지의 비슷한 작품 */
@Component
public class ShowcaseQuery {

    /** 대표 작품: 카드 + 큰 배경 이미지 · 줄거리 · 한줄평 · 왜 골랐는지(label) */
    public record Featured(TitleCard title, String backdropPath, String overview, String oneLiner, String label) {
    }

    static final int FEATURED = 6;
    private static final String BASE = "t.detail_fetched_at is not null and t.poster_path is not null and t.backdrop_path is not null"
            + " and coalesce(t.overview, '') <> ''";

    private final JdbcClient jdbc;
    private final TitleQueryRepository titles;

    public ShowcaseQuery(JdbcClient jdbc, TitleQueryRepository titles) {
        this.jdbc = jdbc;
        this.titles = titles;
    }

    /**
     * 넷플릭스 이번 주 시리즈 · 영화 1~2위, 최근 90일 안에 나온 작품 중 평점 상위, 평점 상위 명작을 섞어 6편.
     * 명작 자리는 날짜마다 바뀌어 매일 다른 작품이 보인다.
     */
    public List<Featured> featured(LocalDate today) {
        Map<Long, String> picks = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                select m.title_id, n.category, n.rank
                from netflix_top10 n join netflix_title_map m using (category, show_title)
                join title t on t.id = m.title_id
                where n.week = (select max(week) from netflix_top10) and n.rank <= 2 and m.title_id is not null
                  and """ + " " + BASE + """

                order by n.rank, n.category desc
                """).query((rs, i) -> picks.putIfAbsent(rs.getLong(1),
                "넷플릭스 " + ("TV".equals(rs.getString(2)) ? "시리즈" : "영화") + " " + rs.getInt(3) + "위"))
                .list();
        jdbc.sql("""
                select t.id from title t join title_quality q on q.title_id = t.id
                where t.release_date between :from and :today and q.combined_pct >= 0.8
                  and exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >= 50)
                  and """ + " " + BASE + """

                order by t.tmdb_popularity desc nulls last limit 6
                """).param("from", today.minusDays(90)).param("today", today)
                .query(Long.class).list().forEach(id -> {
                    if (picks.size() < FEATURED - 1) picks.putIfAbsent(id, "요즘 화제작");
                });
        List<Long> classics = jdbc.sql("""
                select t.id from title t join title_quality q on q.title_id = t.id
                where q.combined_pct >= 0.97
                  and exists (select 1 from rating_raw r where r.title_id = t.id and r.source = 'IMDB' and r.vote_count >= 20000)
                  and exists (select 1 from title_provider tp where tp.title_id = t.id)
                  and """ + " " + BASE + """

                order by t.id
                """).query(Long.class).list();
        for (int i = 0; picks.size() < FEATURED && i < classics.size(); i++) {
            picks.putIfAbsent(classics.get((int) ((today.toEpochDay() * 7 + i) % classics.size())), "오늘의 명작");
        }
        if (picks.isEmpty()) {
            return List.of();
        }
        Map<Long, TitleCard> cards = new HashMap<>();
        titles.cards("t.id in (:ids)", "t.id", Map.of("ids", List.copyOf(picks.keySet())), picks.size(), 0)
                .forEach(c -> cards.put(c.id(), c));
        Map<Long, String[]> extra = new HashMap<>();
        jdbc.sql("""
                select t.id, t.backdrop_path, t.overview, s.one_liner
                from title t left join title_review_summary s on s.title_id = t.id where t.id in (:ids)
                """).param("ids", List.copyOf(picks.keySet())).query((rs, i) -> extra.put(rs.getLong(1),
                new String[] { rs.getString(2), rs.getString(3), rs.getString(4) })).list();
        List<Featured> out = new ArrayList<>();
        picks.forEach((id, label) -> {
            if (cards.containsKey(id) && extra.containsKey(id)) {
                String[] e = extra.get(id);
                out.add(new Featured(cards.get(id), e[0], e[1], e[2], label));
            }
        });
        return out;
    }

    /**
     * 비슷한 작품: 같은 감독 · 작가(3) + 겹치는 태그(2) + 겹치는 장르(1) + 품질점수(3) + 줄거리 · 분위기 임베딩 유사도(12).
     * 같은 종류(영화/드라마) 안에서, 관심 없음 표시한 작품과 표가 너무 적은 작품은 뺀다.
     * 후보는 태그나 감독 · 작가가 겹치거나, 임베딩이 아주 가까운 작품 (임베딩이 아직 없으면 예전처럼 태그 · 감독만).
     */
    static final double EMBED_GATE = 0.72;

    public List<TitleCard> similar(long id, int limit, long userId) {
        List<Long> ids = jdbc.sql("""
                select t.id from title t left join title_quality q on q.title_id = t.id
                left join title_embedding e on e.title_id = t.id
                left join title_embedding src on src.title_id = :id
                where t.id <> :id and t.type = (select type from title where id = :id)
                  and t.detail_fetched_at is not null and t.poster_path is not null
                  and not exists (select 1 from user_reaction ur where ur.title_id = t.id and ur.user_id = :user and ur.reaction = 'DISLIKE')
                  and exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >= 30)
                  and (exists (select 1 from title_tag tt where tt.title_id = t.id
                               and tt.tag_id in (select tag_id from title_tag where title_id = :id))
                       or exists (select 1 from title_credit tc where tc.title_id = t.id and tc.role <> 'CAST'
                               and tc.person_id in (select person_id from title_credit where title_id = :id and role <> 'CAST'))
                       or 1 - (e.embedding <=> src.embedding) >= :embedGate)
                order by
                    3 * (select count(*) from title_credit tc where tc.title_id = t.id and tc.role <> 'CAST'
                         and tc.person_id in (select person_id from title_credit where title_id = :id and role <> 'CAST'))
                  + 2 * (select count(distinct tt.tag_id) from title_tag tt where tt.title_id = t.id
                         and tt.tag_id in (select tag_id from title_tag where title_id = :id))
                  + (select count(*) from title_genre g where g.title_id = t.id
                         and g.genre_code in (select genre_code from title_genre where title_id = :id))
                  + 3 * coalesce(q.combined_pct, 0.3)
                  + 12 * coalesce(1 - (e.embedding <=> src.embedding), 0.5) desc,
                    t.tmdb_popularity desc nulls last, t.id
                limit :limit
                """).param("id", id).param("user", userId).param("limit", limit).param("embedGate", EMBED_GATE).query(Long.class).list();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, TitleCard> cards = new HashMap<>();
        titles.cards("t.id in (:ids)", "t.id", Map.of("ids", ids), ids.size(), 0).forEach(c -> cards.put(c.id(), c));
        Set<Long> order = new LinkedHashSet<>(ids);
        return order.stream().map(cards::get).filter(java.util.Objects::nonNull).toList();
    }
}
