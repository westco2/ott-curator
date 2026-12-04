package dev.seomyeongin.ott.api;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 넷플릭스 TOP 10 제목 ↔ 작품 연결을 관리자가 직접 고친다 (HTTP Basic, ROLE_ADMIN).
 * 직접 정한 연결(manual)은 자동 매칭이 덮어쓰지 않는다. 지우면 다음 넷플릭스 작업 때 자동으로 다시 찾는다.
 */
@RestController
@RequestMapping("/api/admin/netflix-titles")
public class AdminNetflixController {

    private final JdbcClient jdbc;
    private final HomeRows home;

    public AdminNetflixController(JdbcClient jdbc, HomeRows home) {
        this.jdbc = jdbc;
        this.home = home;
    }

    public record MapView(String category, String showTitle, Integer tmdbId, Long titleId, String titleKo,
            boolean manual, String missReason) {
    }

    /** 최근 8주 TOP 10에 오른 제목과 지금 연결 (연결 안 된 것 먼저) */
    @GetMapping
    public List<MapView> list() {
        return jdbc.sql("""
                select distinct n.category, n.show_title, m.tmdb_id, m.title_id, t.title_ko, coalesce(m.manual, false) manual, m.miss_reason
                from netflix_top10 n left join netflix_title_map m using (category, show_title)
                left join title t on t.id = m.title_id
                order by m.title_id is not null, n.category, n.show_title""")
                .query((rs, i) -> new MapView(rs.getString(1), rs.getString(2), (Integer) rs.getObject(3),
                        (Long) rs.getObject(4), rs.getString(5), rs.getBoolean(6), rs.getString(7)))
                .list();
    }

    public record ManualMatch(String category, String showTitle, int tmdbId) {
    }

    /** 이 넷플릭스 제목은 이 TMDB 작품. 작품이 아직 카탈로그에 없으면 들어오는 대로 연결된다. */
    @PutMapping
    public ResponseEntity<MapView> set(@RequestBody ManualMatch m) {
        if (!"FILMS".equals(m.category()) && !"TV".equals(m.category()) || m.showTitle() == null || m.showTitle().isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        jdbc.sql("""
                insert into netflix_title_map (category, show_title, tmdb_id, title_id, manual, miss_reason)
                values (:c, :s, :id, (select id from title where tmdb_id = :id
                                       and type = case :c when 'FILMS' then 'MOVIE' else 'TV' end), true, null)
                on conflict (category, show_title) do update
                set tmdb_id = excluded.tmdb_id, title_id = excluded.title_id, manual = true, miss_reason = null, searched_at = now()
                """).param("c", m.category()).param("s", m.showTitle()).param("id", m.tmdbId()).update();
        home.evict();
        return ResponseEntity.ok(list().stream()
                .filter(v -> v.category().equals(m.category()) && v.showTitle().equals(m.showTitle()))
                .findFirst().orElse(null));
    }

    /** 직접 정한 연결을 풀고 다음 작업 때 자동으로 다시 찾게 한다 */
    @DeleteMapping
    public ResponseEntity<Void> reset(@RequestParam String category, @RequestParam String showTitle) {
        int n = jdbc.sql("delete from netflix_title_map where category = ? and show_title = ?")
                .params(category, showTitle).update();
        home.evict();
        return n == 0 ? ResponseEntity.notFound().build() : ResponseEntity.noContent().build();
    }
}
