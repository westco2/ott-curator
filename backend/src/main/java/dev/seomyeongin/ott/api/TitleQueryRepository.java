package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.seomyeongin.ott.domain.TitleType;

/** 목록 조회용 읽기 쿼리. (필터가 늘어나는 Step 4에서 QueryDSL 기반 동적 쿼리로 교체 예정) */
@Repository
public class TitleQueryRepository {

    private final JdbcClient jdbc;

    public TitleQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record TitleCard(long id, String type, int tmdbId, String titleKo, String originalTitle,
            LocalDate releaseDate, String posterPath, Double tmdbScore, Integer tmdbVotes, Double imdbScore,
            Integer imdbVotes, List<Integer> providerIds) {
    }

    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    public Page<TitleCard> search(TitleType type, Integer providerId, int page, int size) {
        String where = """
                where t.detail_fetched_at is not null
                  and (cast(:type as text) is null or t.type = :type)
                  and (cast(:providerId as integer) is null
                       or exists (select 1 from title_provider tp where tp.title_id = t.id and tp.provider_id = :providerId))
                """;
        Map<String, Object> params = new java.util.HashMap<>();
        params.put("type", type == null ? null : type.name());
        params.put("providerId", providerId);

        long total = jdbc.sql("select count(*) from title t " + where).params(params).query(Long.class).single();
        List<TitleCard> items = jdbc.sql("""
                select t.id, t.type, t.tmdb_id, t.title_ko, t.original_title, t.release_date, t.poster_path,
                       tm.score as tmdb_score, tm.vote_count as tmdb_votes,
                       im.score as imdb_score, im.vote_count as imdb_votes,
                       coalesce((select array_agg(distinct tp.provider_id order by tp.provider_id)
                                 from title_provider tp where tp.title_id = t.id), '{}') as provider_ids
                from title t
                left join rating_raw tm on tm.title_id = t.id and tm.source = 'TMDB'
                left join rating_raw im on im.title_id = t.id and im.source = 'IMDB'
                """ + where + """
                order by t.tmdb_popularity desc nulls last, t.id
                limit :limit offset :offset
                """)
                .params(params)
                .param("limit", size)
                .param("offset", page * size)
                .query((rs, i) -> new TitleCard(rs.getLong("id"), rs.getString("type"), rs.getInt("tmdb_id"),
                        rs.getString("title_ko"), rs.getString("original_title"),
                        rs.getObject("release_date", LocalDate.class), rs.getString("poster_path"),
                        (Double) rs.getObject("tmdb_score", Double.class), (Integer) rs.getObject("tmdb_votes", Integer.class),
                        (Double) rs.getObject("imdb_score", Double.class), (Integer) rs.getObject("imdb_votes", Integer.class),
                        List.of((Integer[]) rs.getArray("provider_ids").getArray())))
                .list();
        return new Page<>(items, page, size, total);
    }
}
