package dev.seomyeongin.ott.normalize;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.normalize.TitleMatcher.Candidate;
import dev.seomyeongin.ott.normalize.TitleMatcher.External;

/**
 * 외부 작품 → 우리 작품 연결. 이미 연결된 것은 그대로 쓰고, 새 작품은 pg_trgm으로 후보를 좁힌 뒤
 * {@link TitleMatcher}로 점수를 매겨 0.9 이상이면 자동 연결, 아니면 match_queue에 올린다.
 */
@Service
public class TitleMatchService {

    private final JdbcClient jdbc;

    public TitleMatchService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Result(Optional<Long> titleId, double confidence, boolean queued) {
    }

    @Transactional
    public Result match(String source, String externalId, External ext) {
        Optional<Long> existing = jdbc.sql("select title_id from external_id where source = ? and external_id = ?")
                .params(source, externalId).query(Long.class).optional();
        if (existing.isPresent()) {
            return new Result(existing, 1.0, false);
        }

        List<Candidate> candidates = candidates(ext);
        Optional<Scored> best = candidates.stream()
                .map(c -> new Scored(c, TitleMatcher.score(ext, c)))
                .max(Comparator.comparingDouble(Scored::score));

        if (best.isPresent() && best.get().score() >= TitleMatcher.AUTO_MATCH_THRESHOLD) {
            jdbc.sql("""
                    insert into external_id (source, external_id, title_id, confidence, matched_by)
                    values (?, ?, ?, ?, 'AUTO')
                    """).params(source, externalId, best.get().candidate().titleId(), best.get().score()).update();
            return new Result(Optional.of(best.get().candidate().titleId()), best.get().score(), false);
        }

        jdbc.sql("""
                insert into match_queue (source, external_id, external_title, external_year, external_type,
                                         candidate_title_id, confidence)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (source, external_id) do update
                    set candidate_title_id = excluded.candidate_title_id, confidence = excluded.confidence
                """)
                .params(source, externalId, ext.title(), ext.year(), ext.type() == null ? null : ext.type().name(),
                        best.map(b -> b.candidate().titleId()).orElse(null),
                        best.map(Scored::score).orElse(null))
                .update();
        return new Result(Optional.empty(), best.map(Scored::score).orElse(0.0), true);
    }

    private record Scored(Candidate candidate, double score) {
    }

    /** 정규화 제목의 trigram 유사도로 후보를 좁힌다 (GIN 인덱스 사용) */
    private List<Candidate> candidates(External ext) {
        String key = Optional.ofNullable(TitleNormalizer.normalize(ext.title()))
                .orElse(TitleNormalizer.normalize(ext.originalTitle()));
        String original = Optional.ofNullable(TitleNormalizer.normalize(ext.originalTitle())).orElse(key);
        if (key == null) {
            return List.of();
        }
        return jdbc.sql("""
                select t.id, t.norm_title, t.norm_original, extract(year from t.release_date)::int as year, t.type,
                       coalesce((select array_agg(p.name) from title_credit c join person p on p.id = c.person_id
                                 where c.title_id = t.id and c.role in ('DIRECTOR', 'CREATOR')), '{}') as directors
                from title t
                where t.norm_title % :key or t.norm_original % :key or t.norm_original % :original
                order by greatest(similarity(t.norm_title, :key), similarity(t.norm_original, :original)) desc
                limit 10
                """)
                .param("key", key)
                .param("original", original)
                .query((rs, i) -> new Candidate(rs.getLong("id"), rs.getString("norm_title"),
                        rs.getString("norm_original"), (Integer) rs.getObject("year"),
                        TitleType.valueOf(rs.getString("type")),
                        Set.of((String[]) rs.getArray("directors").getArray())))
                .list();
    }
}
