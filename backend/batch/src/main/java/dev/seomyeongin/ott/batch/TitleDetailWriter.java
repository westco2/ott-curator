package dev.seomyeongin.ott.batch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.List;

import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.source.tmdb.TitleDetail;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Credit;

/**
 * 작품 상세를 DB에 반영한다. 청크 하나가 한 트랜잭션이다.
 * 장르 · 키워드 · 출연진은 통째로 교체하고, OTT 제공 정보는 first_seen_at을 보존하며 동기화한다.
 */
@Component
public class TitleDetailWriter implements ItemWriter<TitleDetail> {

    private final JdbcTemplate jdbc;

    public TitleDetailWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void write(Chunk<? extends TitleDetail> chunk) {
        for (TitleDetail d : chunk) {
            if (d.notFound()) {
                removeVanished(d.titleId());
                continue;
            }
            updateTitle(d);
            replaceGenresAndKeywords(d);
            replaceCredits(d);
            upsertRating(d);
            upsertReviews(d);
            syncProviders(d);
            syncSeasons(d);
        }
    }

    /**
     * TMDB에서 사라진 작품. 가족이 좋아요 · 봤어요 · 관심 없음을 남긴 작품은 지우지 않는다: 작품을 지우면 표시도 함께 지워지는데,
     * 표시는 이 DB에만 있어 다시 받을 수 없다. 볼 곳만 비우고, 저장해 둔 정보로 내 목록에 계속 보인다.
     */
    private void removeVanished(long titleId) {
        int deleted = jdbc.update("""
                delete from title t where t.id = ?
                  and not exists (select 1 from user_reaction r where r.title_id = t.id)
                  and not exists (select 1 from user_watched w where w.title_id = t.id)
                """, titleId);
        if (deleted == 0) {
            jdbc.update("delete from title_provider where title_id = ?", titleId);
            jdbc.update("update title set detail_fetched_at = now() where id = ?", titleId);   // 다음 확인은 detail-refresh-days 뒤에
        }
    }

    private void updateTitle(TitleDetail d) {
        jdbc.update("""
                update title set imdb_id = ?, title_ko = ?, original_title = ?, title_en = ?, original_language = ?, overview = ?,
                       release_date = ?, runtime_minutes = ?, season_count = ?, episode_count = ?,
                       poster_path = ?, backdrop_path = ?, origin_countries = ?, tmdb_popularity = ?,
                       detail_fetched_at = now(), updated_at = now()
                where id = ?
                """,
                ps -> {
                    int i = 1;
                    ps.setString(i++, d.imdbId());
                    ps.setString(i++, d.titleKo());
                    ps.setString(i++, d.originalTitle());
                    ps.setString(i++, d.titleEn());
                    ps.setString(i++, d.originalLanguage());
                    ps.setString(i++, d.overview());
                    ps.setDate(i++, d.releaseDate() == null ? null : Date.valueOf(d.releaseDate()));
                    ps.setObject(i++, d.runtimeMinutes());
                    ps.setObject(i++, d.seasonCount());
                    ps.setObject(i++, d.episodeCount());
                    ps.setString(i++, d.posterPath());
                    ps.setString(i++, d.backdropPath());
                    ps.setArray(i++, ps.getConnection().createArrayOf("text", d.originCountries().toArray()));
                    ps.setObject(i++, d.popularity());
                    ps.setLong(i, d.titleId());
                });
    }

    private void replaceGenresAndKeywords(TitleDetail d) {
        jdbc.update("delete from title_genre_raw where title_id = ?", d.titleId());
        jdbc.batchUpdate("insert into title_genre_raw (title_id, tmdb_genre_id, name) values (?, ?, ?) on conflict do nothing",
                d.genres(), d.genres().size(), (ps, g) -> {
                    ps.setLong(1, d.titleId());
                    ps.setInt(2, g.id());
                    ps.setString(3, g.name());
                });
        jdbc.update("delete from title_keyword_raw where title_id = ?", d.titleId());
        jdbc.batchUpdate("insert into title_keyword_raw (title_id, tmdb_keyword_id, name) values (?, ?, ?) on conflict do nothing",
                d.keywords(), d.keywords().size(), (ps, k) -> {
                    ps.setLong(1, d.titleId());
                    ps.setInt(2, k.id());
                    ps.setString(3, k.name());
                });
    }

    private void replaceCredits(TitleDetail d) {
        List<Credit> credits = d.credits();
        jdbc.batchUpdate("""
                insert into person (id, name, profile_path) values (?, ?, ?)
                on conflict (id) do update set name = excluded.name, profile_path = excluded.profile_path
                """, credits, credits.size(), (ps, c) -> {
                    ps.setInt(1, c.personId());
                    ps.setString(2, c.name());
                    ps.setString(3, c.profilePath());
                });
        jdbc.update("delete from title_credit where title_id = ?", d.titleId());
        jdbc.batchUpdate("insert into title_credit (title_id, person_id, role, ord, character) values (?, ?, ?, ?, ?)",
                credits, credits.size(), (ps, c) -> {
                    ps.setLong(1, d.titleId());
                    ps.setInt(2, c.personId());
                    ps.setString(3, c.role().name());
                    ps.setInt(4, c.order());
                    ps.setString(5, c.character());
                });
    }

    /** TMDB 쪽 시즌 칸만 갱신한다. IMDb 칸은 IMDb 잡이 채우므로 그대로 둔다. */
    private void syncSeasons(TitleDetail d) {
        if (d.type() != dev.seomyeongin.ott.domain.TitleType.TV) {
            return;
        }
        jdbc.batchUpdate("""
                insert into title_season (title_id, season_number, name, air_date, episode_count, tmdb_score, tmdb_updated_at)
                values (?, ?, ?, ?, ?, ?, now())
                on conflict (title_id, season_number) do update set
                    name = excluded.name, air_date = excluded.air_date, episode_count = excluded.episode_count,
                    tmdb_score = excluded.tmdb_score, tmdb_updated_at = now()
                """, d.seasons(), 100, (ps, s) -> {
                    ps.setLong(1, d.titleId());
                    ps.setInt(2, s.number());
                    ps.setString(3, s.name());
                    ps.setObject(4, s.airDate());
                    ps.setObject(5, s.episodeCount());
                    ps.setObject(6, s.voteAverage());
                });
        // TMDB에서 사라진 시즌: IMDb 정보도 없으면 지우고, 있으면 TMDB 칸만 비운다
        Integer[] numbers = d.seasons().stream().map(TitleDetail.Season::number).toArray(Integer[]::new);
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    delete from title_season
                    where title_id = ? and season_number <> all (?) and imdb_score is null
                    """);
            ps.setLong(1, d.titleId());
            ps.setArray(2, con.createArrayOf("integer", numbers));
            return ps;
        });
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    update title_season set tmdb_score = null, tmdb_updated_at = null
                    where title_id = ? and season_number <> all (?)
                    """);
            ps.setLong(1, d.titleId());
            ps.setArray(2, con.createArrayOf("integer", numbers));
            return ps;
        });
    }

    private void upsertRating(TitleDetail d) {
        if (d.voteAverage() == null || d.voteCount() == null) {
            return;
        }
        jdbc.update("""
                insert into rating_raw (title_id, source, score, vote_count, fetched_at) values (?, 'TMDB', ?, ?, now())
                on conflict (title_id, source) do update
                    set score = excluded.score, vote_count = excluded.vote_count, fetched_at = now()
                """, d.titleId(), d.voteAverage(), d.voteCount());
    }

    private void upsertReviews(TitleDetail d) {
        jdbc.batchUpdate("""
                insert into review_raw (title_id, source, external_id, author, content, content_hash, url, source_created_at)
                values (?, 'TMDB', ?, ?, ?, ?, ?, ?)
                on conflict (source, external_id) do update
                    set content = excluded.content, content_hash = excluded.content_hash, fetched_at = now()
                    where review_raw.content_hash <> excluded.content_hash
                """, d.reviews(), d.reviews().size(), (ps, r) -> {
                    ps.setLong(1, d.titleId());
                    ps.setString(2, r.externalId());
                    ps.setString(3, r.author());
                    ps.setString(4, r.content());
                    ps.setString(5, sha256(r.content()));
                    ps.setString(6, r.url());
                    ps.setTimestamp(7, r.createdAt() == null ? null : Timestamp.from(r.createdAt()));
                });
    }

    /**
     * 수집 대상(enabled) OTT만 반영한다. 이번에 본 제공 정보는 last_seen_at = now()로 갱신하고,
     * 같은 트랜잭션에서 now()보다 오래된 행(= 이번 응답에 없던 행)은 OTT에서 내려간 것이라 지운다.
     */
    private void syncProviders(TitleDetail d) {
        jdbc.batchUpdate("""
                insert into title_provider (title_id, provider_id, monetization)
                select ?, p.id, ? from provider p where p.id = ? and p.enabled
                on conflict (title_id, provider_id, monetization) do update set last_seen_at = now()
                """, d.providers(), d.providers().size(), (ps, o) -> {
                    ps.setLong(1, d.titleId());
                    ps.setString(2, o.monetization().name());
                    ps.setInt(3, o.providerId());
                });
        jdbc.update("delete from title_provider where title_id = ? and last_seen_at < now()", d.titleId());
    }

    static String sha256(String s) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
