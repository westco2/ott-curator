package dev.seomyeongin.ott.review;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 한줄평 입력 만들기: 작품 정보(줄거리 · 장르 · 태그 · 시즌 평점) + 리뷰 집계 + 대표 의견(highlights).
 * 리뷰 원문은 넣지 않는다 (요약 단계에서 원문 인용을 막고, 입력도 짧게).
 */
@Component
public class SummaryPromptBuilder {

    private static final Map<String, String> ASPECT_KO = Map.of("ACTING", "연기", "STORY", "이야기", "DIRECTION", "연출",
            "VISUALS", "영상미", "MUSIC", "음악", "ENDING", "결말");

    private final JdbcClient jdbc;

    public SummaryPromptBuilder(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Prompt(String text, int reviewCount, boolean insufficient) {
    }

    public Prompt build(long titleId, int minReviews) {
        var t = jdbc.sql("""
                select t.type, t.title_ko, t.original_title, t.release_date, t.overview, t.season_count,
                       (select string_agg(g.name_ko, ', ' order by g.sort) from title_genre tg
                        join genre g on g.code = tg.genre_code where tg.title_id = t.id) as genres,
                       (select string_agg(x.name_ko, ', ') from (select tag.name_ko from title_tag tt
                        join tag on tag.id = tt.tag_id where tt.title_id = t.id and tag.active
                        order by tag.category, tag.code limit 12) x) as tags,
                       (select string_agg(p.name, ', ' order by c.ord) from title_credit c join person p on p.id = c.person_id
                        where c.title_id = t.id and c.role in ('DIRECTOR', 'CREATOR')) as directors
                from title t where t.id = ?
                """).param(titleId).query((rs, i) -> new TitleInfo(rs.getString("type"), rs.getString("title_ko"),
                        rs.getString("original_title"), rs.getObject("release_date", LocalDate.class),
                        rs.getString("overview"), (Integer) rs.getObject("season_count"), rs.getString("genres"),
                        rs.getString("tags"), rs.getString("directors")))
                .single();

        StringBuilder sb = new StringBuilder();
        sb.append("작품: ").append(t.titleKo());
        if (t.originalTitle() != null && !t.originalTitle().equals(t.titleKo())) {
            sb.append(" (").append(t.originalTitle()).append(")");
        }
        sb.append("\n종류: ").append("MOVIE".equals(t.type()) ? "영화" : "드라마");
        if (t.releaseDate() != null) {
            sb.append(", ").append(t.releaseDate().getYear()).append("년");
        }
        if (t.seasonCount() != null && t.seasonCount() > 1) {
            sb.append(", 시즌 ").append(t.seasonCount()).append("개");
        }
        line(sb, "감독 · 제작", t.directors());
        line(sb, "장르", t.genres());
        line(sb, "태그", t.tags());
        line(sb, "줄거리", t.overview());

        List<String> seasons = jdbc.sql("""
                select season_number, imdb_score from title_season
                where title_id = ? and season_number > 0 and imdb_votes >= 200 order by season_number
                """).param(titleId).query((rs, i) -> "시즌" + rs.getInt(1) + " " + rs.getBigDecimal(2)).list();
        if (seasons.size() > 1) {
            line(sb, "시즌별 IMDb 평균", String.join(", ", seasons));
        }

        var stats = jdbc.sql("""
                select review_count, positive_count, negative_count, mixed_count
                from title_review_summary where title_id = ?
                """).param(titleId).query((rs, i) -> new Stats(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)))
                .optional().orElse(new Stats(0, 0, 0, 0));

        boolean insufficient = stats.reviewCount() < minReviews;
        sb.append("\n\n리뷰 분석 (").append(stats.reviewCount()).append("개");
        if (insufficient) {
            sb.append(", 리뷰 부족 — 줄거리 · 장르 · 태그 위주로 쓸 것");
        }
        sb.append(")\n");
        if (stats.reviewCount() > 0) {
            sb.append("긍정 ").append(stats.positive()).append(" · 부정 ").append(stats.negative())
                    .append(" · 혼합 ").append(stats.mixed()).append("\n");
            List<String> aspects = jdbc.sql("""
                    select key, (value->>'pos')::int, (value->>'neg')::int
                    from jsonb_each((select aspects from title_review_summary where title_id = ?))
                    order by (value->>'pos')::int + (value->>'neg')::int desc
                    """).param(titleId).query((rs, i) -> ASPECT_KO.getOrDefault(rs.getString(1), rs.getString(1))
                            + " 호평 " + rs.getInt(2) + " / 혹평 " + rs.getInt(3)).list();
            if (!aspects.isEmpty()) {
                sb.append("측면별: ").append(String.join(", ", aspects)).append("\n");
            }
            // 대표 의견: 스포일러가 아닌 것 중 긍정 · 부정을 골고루 (확신도 높은 순)
            List<String> highlights = jdbc.sql("""
                    with distinct_highlights as (
                        select distinct on (h) a.sentiment, h, a.confidence, a.review_id
                        from review_analysis a join review_raw r on r.id = a.review_id
                        cross join lateral unnest(a.highlights) h
                        where r.title_id = ? and r.excluded_reason is null and not a.spoiler and a.sentiment <> 'NONE'
                        order by h, a.confidence desc, a.review_id
                    )
                    select sentiment, h from distinct_highlights
                    order by row_number() over (partition by sentiment order by confidence desc, review_id), sentiment
                    limit 16
                    """).param(titleId).query((rs, i) -> "- [" + label(rs.getString(1)) + "] " + rs.getString(2)).list();
            if (!highlights.isEmpty()) {
                sb.append("대표 의견:\n").append(String.join("\n", highlights));
            }
        }
        return new Prompt(sb.toString().strip(), stats.reviewCount(), insufficient);
    }

    private static String label(String sentiment) {
        return switch (sentiment) {
            case "POSITIVE" -> "긍정";
            case "NEGATIVE" -> "부정";
            default -> "혼합";
        };
    }

    private static void line(StringBuilder sb, String label, String value) {
        if (value != null && !value.isBlank()) {
            sb.append("\n").append(label).append(": ").append(value.strip());
        }
    }

    private record TitleInfo(String type, String titleKo, String originalTitle, LocalDate releaseDate, String overview,
            Integer seasonCount, String genres, String tags, String directors) {
    }

    private record Stats(int reviewCount, int positive, int negative, int mixed) {
    }
}
