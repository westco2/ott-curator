package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import dev.seomyeongin.ott.domain.TitleType;

/**
 * 목록 · 검색 · 홈 줄에서 쓰는 카드 조회. 조건과 정렬만 바꿔 같은 카드 SQL을 재사용한다.
 * 카드의 OTT 로고와 OTT 필터는 구독료 안에서 볼 수 있는 곳만(title_ott) 본다. 대여 · 구매는 상세 화면에 따로 보인다.
 */
@Repository
public class TitleQueryRepository {

    private final JdbcClient jdbc;

    public TitleQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** titleEn은 화면에 보이지 않고, 검색 화면이 제목이 맞는 작품인지 가리는 데 쓴다 */
    public record TitleCard(long id, String type, int tmdbId, String titleKo, String originalTitle, String titleEn,
            LocalDate releaseDate, String posterPath, Double tmdbScore, Integer tmdbVotes, Double imdbScore,
            Integer imdbVotes, Double qualityPct, List<String> genres, List<Integer> providerIds) {
    }

    /** 정렬: 인기순(TMDB 인기도) · 평점순(정규화 품질점수) · 최신순(공개일) */
    public enum Sort {
        POPULAR("t.tmdb_popularity desc nulls last, t.id"),
        QUALITY("q.quality_score desc nulls last, t.tmdb_popularity desc nulls last, t.id"),
        LATEST("t.release_date desc nulls last, t.tmdb_popularity desc nulls last, t.id");

        final String orderBy;

        Sort(String orderBy) {
            this.orderBy = orderBy;
        }
    }

    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    public record GenreCount(String code, String nameKo, long count) {
    }

    public List<GenreCount> genres() {
        return jdbc.sql("""
                select g.code, g.name_ko, count(tg.title_id) as cnt
                from genre g left join title_genre tg on tg.genre_code = g.code
                group by g.code, g.name_ko, g.sort order by g.sort
                """).query((rs, i) -> new GenreCount(rs.getString(1), rs.getString(2), rs.getLong(3))).list();
    }

    public Page<TitleCard> search(TitleType type, Integer providerId, String genre, Sort sort, int page, int size) {
        String where = """
                t.detail_fetched_at is not null
                and (cast(:type as text) is null or t.type = :type)
                and (cast(:providerId as integer) is null
                     or exists (select 1 from title_ott tp where tp.title_id = t.id and tp.provider_id = :providerId))
                and (cast(:genre as text) is null
                     or exists (select 1 from title_genre tg where tg.title_id = t.id and tg.genre_code = :genre))
                """;
        Map<String, Object> params = new HashMap<>();
        params.put("type", type == null ? null : type.name());
        params.put("providerId", providerId);
        params.put("genre", genre);
        long total = count(where, params);
        return new Page<>(cards(where, sort.orderBy, params, size, page * size), page, size, total);
    }

    /**
     * 제목 검색. 정규화 제목(공백 · 기호 · 대소문자 무시)으로 한글 제목 · 원제 · 영어 제목을 함께 찾고,
     * 검색어가 초성만으로 되어 있으면("ㅇㅈㅇㄱㅇ") 초성으로 찾는다.
     * 정확히 같은 제목 → 앞부분 일치 → 비슷한 정도 → 인기 순.
     */
    public List<TitleCard> searchByTitle(String query, int limit) {
        // 초성 판별은 정규화 전에: NFKC가 호환 자모(ㄱ)를 첫가끝 자모(ᄀ)로 바꾸기 때문
        String compact = query.replaceAll("\\s+", "");
        if (!compact.isEmpty() && isChoseongOnly(compact)) {
            return cards("t.detail_fetched_at is not null and t.choseong like '%' || :q || '%'",
                    "(t.choseong = :q) desc, (t.choseong like :q || '%') desc, t.tmdb_popularity desc nulls last, t.id",
                    Map.of("q", compact), limit, 0);
        }
        String normalized = dev.seomyeongin.ott.normalize.TitleNormalizer.normalize(query);
        if (normalized == null || normalized.isEmpty()) {
            return List.of();
        }
        Map<String, Object> params = Map.of("q", normalized);
        return cards("""
                t.detail_fetched_at is not null
                and (t.norm_title like '%' || :q || '%' or t.norm_original like '%' || :q || '%'
                     or t.norm_en like '%' || :q || '%'
                     or (length(:q) >= 3 and (t.norm_title % :q or t.norm_original % :q or t.norm_en % :q)))
                """, """
                (:q in (t.norm_title, t.norm_original, t.norm_en)) is true desc,
                (t.norm_title like :q || '%' or t.norm_original like :q || '%' or t.norm_en like :q || '%') is true desc,
                (t.norm_title like '%' || :q || '%' or t.norm_original like '%' || :q || '%'
                    or t.norm_en like '%' || :q || '%') is true desc,
                greatest(similarity(t.norm_title, :q), similarity(t.norm_original, :q), similarity(t.norm_en, :q)) desc nulls last,
                t.tmdb_popularity desc nulls last, t.id
                """, params, limit, 0);
    }

    static boolean isChoseongOnly(String s) {
        return s.codePoints().allMatch(cp -> cp >= 'ㄱ' && cp <= 'ㅎ');
    }

    /** 공통 카드 조회: where · order by는 이 클래스 안에서만 만든다 (사용자 입력은 파라미터로만) */
    public List<TitleCard> cards(String where, String orderBy, Map<String, Object> params, int limit, int offset) {
        return jdbc.sql("""
                select t.id, t.type, t.tmdb_id, t.title_ko, t.original_title, t.title_en, t.release_date, t.poster_path,
                       tm.score::float8 as tmdb_score, tm.vote_count as tmdb_votes,
                       im.score::float8 as imdb_score, im.vote_count as imdb_votes,
                       q.combined_pct::float8 as quality_pct,
                       coalesce((select array_agg(g.name_ko order by g.sort) from title_genre tg
                                 join genre g on g.code = tg.genre_code where tg.title_id = t.id), '{}') as genres,
                       coalesce((select array_agg(distinct tp.provider_id order by tp.provider_id)
                                 from title_ott tp where tp.title_id = t.id), '{}') as provider_ids
                from title t
                left join rating_raw tm on tm.title_id = t.id and tm.source = 'TMDB'
                left join rating_raw im on im.title_id = t.id and im.source = 'IMDB'
                left join title_quality q on q.title_id = t.id
                where """ + " " + where + "\norder by " + orderBy + "\nlimit :limit offset :offset")
                .params(params)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, i) -> new TitleCard(rs.getLong("id"), rs.getString("type"), rs.getInt("tmdb_id"),
                        rs.getString("title_ko"), rs.getString("original_title"), rs.getString("title_en"),
                        rs.getObject("release_date", LocalDate.class), rs.getString("poster_path"),
                        (Double) rs.getObject("tmdb_score", Double.class), (Integer) rs.getObject("tmdb_votes", Integer.class),
                        (Double) rs.getObject("imdb_score", Double.class), (Integer) rs.getObject("imdb_votes", Integer.class),
                        (Double) rs.getObject("quality_pct", Double.class),
                        List.of((String[]) rs.getArray("genres").getArray()),
                        List.of((Integer[]) rs.getArray("provider_ids").getArray())))
                .list();
    }

    long count(String where, Map<String, Object> params) {
        return jdbc.sql("select count(*) from title t left join title_quality q on q.title_id = t.id where " + where)
                .params(params).query(Long.class).single();
    }
}
