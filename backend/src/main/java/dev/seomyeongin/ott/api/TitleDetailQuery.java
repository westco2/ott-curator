package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 작품 상세 화면용 조회: 기본 정보 · 평점 · 품질 · OTT · 출연진 · 태그 · 리뷰 여론 · 시즌 */
@Repository
public class TitleDetailQuery {

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public TitleDetailQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record TitleView(long id, String type, int tmdbId, String imdbId, String titleKo, String originalTitle,
            String overview, LocalDate releaseDate, Integer runtimeMinutes, Integer seasonCount, Integer episodeCount,
            String posterPath, String backdropPath, List<String> originCountries,
            Rating tmdb, Rating imdb, Quality quality, List<String> genres, List<TagView> tags,
            List<CreditView> credits, List<ProviderOffer> providers, ReviewSummary reviews, List<AwardView> awards,
            String reaction, boolean inWatchlist, java.time.OffsetDateTime watchedAt) {
    }

    /** ceremony가 null이면 그 밖의 시상식 */
    public record AwardView(String ceremony, String nameKo, String nameEn, String result, Integer year) {
    }

    public record Rating(double score, int votes) {
    }

    public record Quality(Double combinedPct, Double genrePct, Double qualityScore) {
    }

    public record TagView(String code, String nameKo, String category) {
    }

    public record CreditView(String name, String role, String character, String profilePath) {
    }

    public record ProviderOffer(int providerId, String name, String logoPath, String monetization) {
    }

    public record AspectStat(int pos, int neg, int neu) {
    }

    public record ReviewSummary(int reviewCount, int positiveCount, int negativeCount, int mixedCount,
            Double positiveRatio, Map<String, AspectStat> aspects, String oneLiner, List<String> pros,
            List<String> cons, String recommendFor, String notFor, String consensus, Boolean insufficientReviews,
            String summaryModel) {
    }

    public record SeasonView(int seasonNumber, String name, LocalDate airDate, Integer episodeCount, Double tmdbScore,
            Double imdbScore, Integer imdbVotes, Integer imdbRatedEpisodes) {
    }

    /** userId: 좋아요 · 보고 싶어요 · 봤어요를 볼 사람 (로그인 안 했으면 0 → 모두 비어 있음) */
    public Optional<TitleView> find(long id, long userId) {
        return jdbc.sql("""
                select t.*, tm.score::float8 as tmdb_score, tm.vote_count as tmdb_votes,
                       im.score::float8 as imdb_score, im.vote_count as imdb_votes,
                       q.combined_pct::float8 as combined_pct, q.genre_pct::float8 as genre_pct,
                       q.quality_score::float8 as quality_score,
                       (select reaction from user_reaction ur where ur.title_id = t.id and ur.user_id = :user) as reaction,
                       exists (select 1 from user_watchlist w where w.title_id = t.id and w.user_id = :user) as in_watchlist,
                       (select watched_at from user_watched w where w.title_id = t.id and w.user_id = :user) as watched_at
                from title t
                left join rating_raw tm on tm.title_id = t.id and tm.source = 'TMDB'
                left join rating_raw im on im.title_id = t.id and im.source = 'IMDB'
                left join title_quality q on q.title_id = t.id
                where t.id = :id and t.detail_fetched_at is not null
                """).param("id", id).param("user", userId).query((rs, i) -> new TitleView(rs.getLong("id"), rs.getString("type"),
                        rs.getInt("tmdb_id"), rs.getString("imdb_id"), rs.getString("title_ko"),
                        rs.getString("original_title"), rs.getString("overview"),
                        rs.getObject("release_date", LocalDate.class), (Integer) rs.getObject("runtime_minutes"),
                        (Integer) rs.getObject("season_count"), (Integer) rs.getObject("episode_count"),
                        rs.getString("poster_path"), rs.getString("backdrop_path"),
                        rs.getArray("origin_countries") == null ? List.of()
                                : List.of((String[]) rs.getArray("origin_countries").getArray()),
                        rs.getObject("tmdb_score") == null ? null
                                : new Rating(rs.getDouble("tmdb_score"), rs.getInt("tmdb_votes")),
                        rs.getObject("imdb_score") == null ? null
                                : new Rating(rs.getDouble("imdb_score"), rs.getInt("imdb_votes")),
                        new Quality((Double) rs.getObject("combined_pct", Double.class),
                                (Double) rs.getObject("genre_pct", Double.class),
                                (Double) rs.getObject("quality_score", Double.class)),
                        genres(id), tags(id), credits(id), providers(id), reviews(id).orElse(null), awards(id),
                        rs.getString("reaction"), rs.getBoolean("in_watchlist"),
                        rs.getObject("watched_at", java.time.OffsetDateTime.class)))
                .optional();
    }

    public List<SeasonView> seasons(long titleId) {
        return jdbc.sql("""
                select season_number, name, air_date, episode_count, tmdb_score::float8 as tmdb_score,
                       imdb_score::float8 as imdb_score, imdb_votes, imdb_rated_episodes
                from title_season where title_id = ? order by season_number
                """).param(titleId).query((rs, i) -> new SeasonView(rs.getInt("season_number"), rs.getString("name"),
                        rs.getObject("air_date", LocalDate.class), (Integer) rs.getObject("episode_count"),
                        (Double) rs.getObject("tmdb_score", Double.class), (Double) rs.getObject("imdb_score", Double.class),
                        (Integer) rs.getObject("imdb_votes"), (Integer) rs.getObject("imdb_rated_episodes")))
                .list();
    }

    public boolean exists(long titleId) {
        return jdbc.sql("select exists (select 1 from title where id = ? and detail_fetched_at is not null)")
                .param(titleId).query(Boolean.class).single();
    }

    /**
     * 주요 시상식 먼저(정해 둔 순서), 수상 먼저, 최근 먼저. 같은 상을 받기도 하고 후보에도 오른 경우는 수상만 남긴다.
     */
    private List<AwardView> awards(long id) {
        String order = String.join(",", dev.seomyeongin.ott.source.wikidata.AwardCeremonies.ORDER.stream()
                .map(c -> "'" + c.replace("'", "''") + "'").toList());
        return jdbc.sql("""
                select a.ceremony, a.name_ko, a.name_en, a.result, nullif(a.year, 0) as year from title_award a
                where a.title_id = ? and not (a.result = 'NOMINATED' and exists (
                    select 1 from title_award w where w.title_id = a.title_id and w.award_qid = a.award_qid
                      and w.result = 'WON' and w.year = a.year))
                order by array_position(array[%s]::text[], a.ceremony) nulls last,
                         a.result desc, a.year desc, a.name_ko nulls last, a.name_en
                """.formatted(order)).param(id).query((rs, i) -> new AwardView(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), (Integer) rs.getObject(5))).list();
    }

    private List<String> genres(long id) {
        return jdbc.sql("""
                select g.name_ko from title_genre tg join genre g on g.code = tg.genre_code
                where tg.title_id = ? order by g.sort
                """).param(id).query(String.class).list();
    }

    private List<TagView> tags(long id) {
        return jdbc.sql("""
                select distinct tag.code, tag.name_ko, tag.category from title_tag tt join tag on tag.id = tt.tag_id
                where tt.title_id = ? and tag.active order by tag.category, tag.code
                """).param(id).query((rs, i) -> new TagView(rs.getString(1), rs.getString(2), rs.getString(3))).list();
    }

    private List<CreditView> credits(long id) {
        return jdbc.sql("""
                select p.name, c.role, c.character, p.profile_path from title_credit c join person p on p.id = c.person_id
                where c.title_id = ? order by case c.role when 'CAST' then 1 else 0 end, c.ord
                """).param(id).query((rs, i) -> new CreditView(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4))).list();
    }

    private List<ProviderOffer> providers(long id) {
        return jdbc.sql("""
                select p.id, p.name, p.logo_path, tp.monetization from title_provider tp join provider p on p.id = tp.provider_id
                where tp.title_id = ? and p.enabled order by p.display_priority, tp.monetization
                """).param(id).query((rs, i) -> new ProviderOffer(rs.getInt(1), rs.getString(2), rs.getString(3),
                        rs.getString(4))).list();
    }

    private Optional<ReviewSummary> reviews(long id) {
        return jdbc.sql("select *, aspects::text as aspects_json from title_review_summary where title_id = ?")
                .param(id).query((rs, i) -> new ReviewSummary(rs.getInt("review_count"), rs.getInt("positive_count"),
                        rs.getInt("negative_count"), rs.getInt("mixed_count"),
                        rs.getObject("positive_ratio") == null ? null : rs.getDouble("positive_ratio"),
                        json.readValue(rs.getString("aspects_json"), new TypeReference<Map<String, AspectStat>>() {
                        }),
                        rs.getString("one_liner"), textArray(rs.getArray("pros")), textArray(rs.getArray("cons")),
                        rs.getString("recommend_for"), rs.getString("not_for"), rs.getString("consensus"),
                        (Boolean) rs.getObject("insufficient_reviews"), rs.getString("summary_model")))
                .optional();
    }

    private static List<String> textArray(java.sql.Array array) throws java.sql.SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }
}
