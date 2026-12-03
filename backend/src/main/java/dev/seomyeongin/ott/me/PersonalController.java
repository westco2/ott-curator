package dev.seomyeongin.ott.me;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.api.TitleDetailQuery;
import dev.seomyeongin.ott.auth.CurrentUser;
import dev.seomyeongin.ott.api.TitleQueryRepository;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** Step 5 개인 기능: 구독 OTT, 보고 싶어요 · 봤어요, 내 목록, 나를 위한 줄, 뜻으로 찾는 검색 */
@RestController
@RequestMapping("/api")
@Validated
public class PersonalController {

    public record SubscriptionBody(List<Integer> providerIds) {
    }

    public record LibraryItem(TitleCard title, boolean inWatchlist, OffsetDateTime watchedAt, String reaction,
            OffsetDateTime at) {
    }

    public record Library(List<LibraryItem> watchlist, List<LibraryItem> watched, List<LibraryItem> liked,
            List<LibraryItem> disliked) {
    }

    /** 홈 줄과 같은 모양 + 카드마다 이유 한 줄. reasonIcon: 이유 앞에 그릴 아이콘 ("heart" = 좋아요 표시한 작품 때문) */
    public record PersonalRow(String key, String title, String subtitle, String kind, List<TitleCard> items,
            List<Integer> ranks, List<String> reasons, String reasonIcon) {
    }

    public record PersonalRows(boolean coldStart, int likeCount, int minLikes, List<PersonalRow> rows) {
    }

    private final JdbcClient jdbc;
    private final TitleDetailQuery details;
    private final TitleQueryRepository titles;
    private final Subscriptions subscriptions;
    private final TasteRecommender taste;
    private final SemanticSearch semantic;
    private final CurrentUser currentUser;

    public PersonalController(JdbcClient jdbc, TitleDetailQuery details, TitleQueryRepository titles,
            Subscriptions subscriptions, TasteRecommender taste, SemanticSearch semantic, CurrentUser currentUser) {
        this.currentUser = currentUser;
        this.jdbc = jdbc;
        this.details = details;
        this.titles = titles;
        this.subscriptions = subscriptions;
        this.taste = taste;
        this.semantic = semantic;
    }

    // ── 구독 OTT ──
    @GetMapping("/me/subscriptions")
    public List<Integer> subscriptions() {
        return subscriptions.list(currentUser.require());
    }

    @PutMapping("/me/subscriptions")
    public List<Integer> setSubscriptions(@RequestBody SubscriptionBody body) {
        return subscriptions.replace(currentUser.require(), body == null ? List.of() : body.providerIds());
    }

    // ── 보고 싶어요 · 봤어요 (서로 따로) ──
    @PutMapping("/titles/{id}/watchlist")
    public ResponseEntity<Void> addWatchlist(@PathVariable long id) {
        return mark(id, "insert into user_watchlist (user_id, title_id) values (?, ?) on conflict do nothing");
    }

    @DeleteMapping("/titles/{id}/watchlist")
    public ResponseEntity<Void> removeWatchlist(@PathVariable long id) {
        jdbc.sql("delete from user_watchlist where user_id = ? and title_id = ?").params(currentUser.require(), id).update();
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/titles/{id}/watched")
    public ResponseEntity<Void> addWatched(@PathVariable long id) {
        return mark(id, "insert into user_watched (user_id, title_id) values (?, ?) on conflict (user_id, title_id) do update set watched_at = now()");
    }

    @DeleteMapping("/titles/{id}/watched")
    public ResponseEntity<Void> removeWatched(@PathVariable long id) {
        jdbc.sql("delete from user_watched where user_id = ? and title_id = ?").params(currentUser.require(), id).update();
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<Void> mark(long id, String sql) {
        if (!details.exists(id)) {
            return ResponseEntity.notFound().build();
        }
        jdbc.sql(sql).params(currentUser.require(), id).update();
        return ResponseEntity.noContent().build();
    }

    // ── 내 목록 ──
    @GetMapping("/me/library")
    public Library library() {
        long user = currentUser.require();
        record Row(long id, boolean inWatchlist, OffsetDateTime listedAt, OffsetDateTime watchedAt, String reaction,
                OffsetDateTime reactedAt) {
        }
        List<Row> rows = jdbc.sql("""
                select ids.id, w.created_at as listed_at, v.watched_at, r.reaction, r.created_at as reacted_at
                from (select title_id as id from user_watchlist where user_id = :user
                      union select title_id from user_watched where user_id = :user
                      union select title_id from user_reaction where user_id = :user) ids
                left join user_watchlist w on w.title_id = ids.id and w.user_id = :user
                left join user_watched v on v.title_id = ids.id and v.user_id = :user
                left join user_reaction r on r.title_id = ids.id and r.user_id = :user
                """).param("user", user).query((rs, i) -> new Row(rs.getLong("id"), rs.getObject("listed_at") != null,
                        rs.getObject("listed_at", OffsetDateTime.class), rs.getObject("watched_at", OffsetDateTime.class),
                        rs.getString("reaction"), rs.getObject("reacted_at", OffsetDateTime.class)))
                .list();
        Map<Long, TitleCard> cards = cards(rows.stream().map(Row::id).toList());
        java.util.function.BiFunction<Row, OffsetDateTime, LibraryItem> item = (r, at) -> new LibraryItem(cards.get(r.id()),
                r.inWatchlist(), r.watchedAt(), r.reaction(), at);
        java.util.function.Function<java.util.stream.Stream<LibraryItem>, List<LibraryItem>> sorted = s -> s
                .filter(i -> i.title() != null)
                .sorted(java.util.Comparator.comparing(LibraryItem::at).reversed()).toList();
        return new Library(
                sorted.apply(rows.stream().filter(Row::inWatchlist).map(r -> item.apply(r, r.listedAt()))),
                sorted.apply(rows.stream().filter(r -> r.watchedAt() != null).map(r -> item.apply(r, r.watchedAt()))),
                sorted.apply(rows.stream().filter(r -> "LIKE".equals(r.reaction())).map(r -> item.apply(r, r.reactedAt()))),
                sorted.apply(rows.stream().filter(r -> "DISLIKE".equals(r.reaction())).map(r -> item.apply(r, r.reactedAt()))));
    }

    // ── 홈 맨 위 개인 줄 ──
    @GetMapping("/me/rows")
    public PersonalRows rows() {
        long user = currentUser.require();
        List<PersonalRow> rows = new ArrayList<>();

        // 1) 보고 싶어요 (최근 담은 순). 이미 본 작품이면 "다시 보기"
        List<Long> listed = jdbc.sql("select title_id from user_watchlist where user_id = ? order by created_at desc limit 40")
                .param(user).query(Long.class).list();
        Set<Long> watched = new HashSet<>(jdbc.sql("select title_id from user_watched where user_id = ?").param(user).query(Long.class).list());
        if (!listed.isEmpty()) {
            List<TitleCard> items = ordered(listed);
            rows.add(new PersonalRow("watchlist", "보고 싶어요", items.size() + "편", "ROW", items, null,
                    items.stream().map(c -> watched.contains(c.id()) ? "다시 보기" : null).toList(), null));
        }

        // 2) 나를 위한 추천 + 3) ‘○○’ 좋아하셨다면 (매일 다른 ❤️ 작품 2개)
        TasteRecommender.Result result = taste.recommend(user, 24);
        if (!result.coldStart() && !result.picks().isEmpty()) {
            rows.add(new PersonalRow("for-you", "나를 위한 추천", "좋아요 " + result.likeCount() + "편을 바탕으로 · 매일 새로", "ROW",
                    result.picks().stream().map(TasteRecommender.Pick::title).toList(), null,
                    result.picks().stream().map(p -> p.becauseTitle()
                            + (p.sharedTags().isEmpty() ? "" : " · " + String.join(" · ", p.sharedTags()))).toList(),
                    "heart"));
            Set<Long> shown = TasteRecommender.idsOf(result.picks());
            List<Long> likes = new ArrayList<>(result.byLike().keySet());
            java.util.Collections.shuffle(likes, new Random(LocalDate.now(ZoneId.of("Asia/Seoul")).toEpochDay()));
            int added = 0;
            for (Long like : likes) {
                List<Long> near = result.byLike().get(like).stream().filter(id -> !shown.contains(id)).limit(15).toList();
                if (near.size() < 5) continue;
                rows.add(new PersonalRow("because-" + like, "‘" + result.likeTitles().get(like) + "’ 좋아하셨다면",
                        "분위기 · 이야기가 비슷한 작품", "ROW", ordered(near), null, null, null));
                if (++added == 2) break;
            }
        }

        // 4) 다시 볼까요? 봤고 ❤️ 표시한 작품, 오래전에 본 것부터 (보고 싶어요에 이미 있으면 뺀다)
        List<Long> rewatch = jdbc.sql("""
                select v.title_id from user_watched v
                join user_reaction r on r.title_id = v.title_id and r.user_id = v.user_id and r.reaction = 'LIKE'
                where v.user_id = ? and not exists (select 1 from user_watchlist w where w.title_id = v.title_id and w.user_id = v.user_id)
                order by v.watched_at limit 20
                """).param(user).query(Long.class).list();
        if (!rewatch.isEmpty()) {
            rows.add(new PersonalRow("rewatch", "다시 볼까요?", "봤고 좋아요한 작품", "ROW", ordered(rewatch), null, null, null));
        }
        return new PersonalRows(result.coldStart(), result.likeCount(), TasteRecommender.MIN_LIKES, rows);
    }

    /** 처음 쓸 때: ❤️ 고를 작품 */
    @GetMapping("/me/starter")
    public List<TitleCard> starter() {
        return taste.starter(currentUser.require(), 30);
    }

    // ── 뜻으로 찾는 검색 ──
    @GetMapping("/search/semantic")
    public List<SemanticSearch.Hit> semantic(@RequestParam @Size(min = 2, max = 200) String q,
            @RequestParam(defaultValue = "24") @Min(1) @Max(60) int limit,
            @RequestParam(defaultValue = "false") boolean mine) {
        return semantic.search(q, limit, mine, currentUser.idOrAnonymous());
    }

    private Map<Long, TitleCard> cards(List<Long> ids) {
        Map<Long, TitleCard> out = new HashMap<>();
        if (!ids.isEmpty()) {
            titles.cards("t.id in (:ids)", "t.id", Map.of("ids", ids), ids.size(), 0).forEach(c -> out.put(c.id(), c));
        }
        return out;
    }

    private List<TitleCard> ordered(List<Long> ids) {
        Map<Long, TitleCard> cards = cards(ids);
        return ids.stream().map(cards::get).filter(java.util.Objects::nonNull).toList();
    }
}
