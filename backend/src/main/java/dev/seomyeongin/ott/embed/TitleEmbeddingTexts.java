package dev.seomyeongin.ott.embed;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 작품 하나를 임베딩할 글로 만든다: 종류 · 연도 · 나라 · 장르 · 태그 · 키워드 · 감독 · 주연 · 줄거리 · 한줄평.
 * "송강호 나오는 블랙코미디"처럼 사람 이름이나 분위기로 찾아도 걸리도록 사람 이름과 태그를 함께 넣는다.
 * 제목은 넣지 않는다: 넣으면 '블랙 미러' → '블랙 썸머' · '블랙리스트'처럼 제목 낱말만 같은 작품이 가깝게 나온다
 * (제목으로 찾기는 제목 검색이 맡고, "기생충 같은 영화"는 {@code QueryHints}가 제목을 찾아 그 작품 임베딩을 섞는다).
 */
@Component
public class TitleEmbeddingTexts {

    private final JdbcClient jdbc;

    public TitleEmbeddingTexts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<Long, String> load(List<Long> ids) {
        Map<Long, String> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                select t.id, t.type, t.title_ko, t.original_title, extract(year from t.release_date)::int as year,
                       array_to_string(t.origin_countries, ', ') as countries,
                       left(regexp_replace(coalesce(t.overview, ''), '\\s+', ' ', 'g'), 700) as overview,
                       (select string_agg(g.name_ko, ', ' order by g.sort) from title_genre tg
                        join genre g on g.code = tg.genre_code where tg.title_id = t.id) as genres,
                       (select string_agg(distinct tag.name_ko, ', ') from title_tag tt
                        join tag on tag.id = tt.tag_id where tt.title_id = t.id) as tags,
                       (select string_agg(name, ', ') from (select k.name from title_keyword_raw k
                        where k.title_id = t.id order by k.tmdb_keyword_id limit 15) x) as keywords,
                       (select string_agg(p.name, ', ') from (select distinct p.name from title_credit c
                        join person p on p.id = c.person_id where c.title_id = t.id and c.role <> 'CAST' limit 3) p) as makers,
                       (select string_agg(name, ', ') from (select p.name from title_credit c join person p on p.id = c.person_id
                        where c.title_id = t.id and c.role = 'CAST' order by c.ord limit 4) x) as cast_names,
                       s.one_liner
                from title t left join title_review_summary s on s.title_id = t.id
                where t.id in (:ids)
                """).param("ids", ids).query((rs, i) -> {
            StringBuilder sb = new StringBuilder();
            sb.append("종류: ").append("MOVIE".equals(rs.getString("type")) ? "영화" : "드라마 시리즈");
            if (rs.getObject("year") != null) sb.append(", ").append(rs.getInt("year")).append("년");
            append(sb, "나라", rs.getString("countries"));
            append(sb, "장르", rs.getString("genres"));
            append(sb, "특징", rs.getString("tags"));
            append(sb, "키워드", rs.getString("keywords"));
            append(sb, "감독·제작", rs.getString("makers"));
            append(sb, "출연", rs.getString("cast_names"));
            append(sb, "줄거리", rs.getString("overview"));
            append(sb, "한줄평", rs.getString("one_liner"));
            return out.put(rs.getLong("id"), sb.toString());
        }).list();
        return out;
    }

    private static void append(StringBuilder sb, String label, String value) {
        if (value != null && !value.isBlank()) {
            sb.append('\n').append(label).append(": ").append(value);
        }
    }
}
