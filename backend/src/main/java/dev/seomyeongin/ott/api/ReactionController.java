package dev.seomyeongin.ott.api;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;

/** ❤️ / 🚫 표시. 추천에서 ❤️와 비슷한 작품을 올리고 🚫는 뺀다. */
@RestController
@RequestMapping("/api")
public class ReactionController {

    public enum Reaction { LIKE, DISLIKE }

    public record ReactionBody(Reaction reaction) {
    }

    public record ReactedCard(TitleCard title, Reaction reaction) {
    }

    private final JdbcClient jdbc;
    private final TitleQueryRepository titles;
    private final TitleDetailQuery details;
    private final dev.seomyeongin.ott.auth.CurrentUser currentUser;

    public ReactionController(JdbcClient jdbc, TitleQueryRepository titles, TitleDetailQuery details,
            dev.seomyeongin.ott.auth.CurrentUser currentUser) {
        this.currentUser = currentUser;
        this.jdbc = jdbc;
        this.titles = titles;
        this.details = details;
    }

    @PutMapping("/titles/{id}/reaction")
    public ResponseEntity<Void> set(@PathVariable long id, @RequestBody ReactionBody body) {
        if (body == null || body.reaction() == null) {
            return ResponseEntity.badRequest().build();
        }
        if (!details.exists(id)) {
            return ResponseEntity.notFound().build();
        }
        jdbc.sql("""
                insert into user_reaction (user_id, title_id, reaction) values (?, ?, ?)
                on conflict (user_id, title_id) do update set reaction = excluded.reaction, created_at = now()
                """).params(currentUser.require(), id, body.reaction().name()).update();
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/titles/{id}/reaction")
    public ResponseEntity<Void> clear(@PathVariable long id) {
        jdbc.sql("delete from user_reaction where user_id = ? and title_id = ?").params(currentUser.require(), id).update();
        return ResponseEntity.noContent().build();
    }

    /** 최근에 표시한 순서 */
    @GetMapping("/reactions")
    public List<ReactedCard> list() {
        List<Object[]> rows = jdbc.sql("select title_id, reaction from user_reaction where user_id = ? order by created_at desc")
                .param(currentUser.require()).query((rs, i) -> new Object[] { rs.getLong(1), rs.getString(2) }).list();
        if (rows.isEmpty()) {
            return List.of();
        }
        java.util.Map<Long, TitleCard> cards = new java.util.HashMap<>();
        titles.cards("t.id in (:ids)", "t.id", java.util.Map.of("ids", rows.stream().map(r -> (Long) r[0]).toList()),
                rows.size(), 0).forEach(c -> cards.put(c.id(), c));
        return rows.stream().filter(r -> cards.containsKey((Long) r[0]))
                .map(r -> new ReactedCard(cards.get((Long) r[0]), Reaction.valueOf((String) r[1]))).toList();
    }
}
