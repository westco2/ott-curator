package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 오늘 OTT 목록과 저장된 OTT 정보가 다른 작품만 그날 상세를 다시 받는다 */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class ProviderChangedIntegrationTest {

    @Autowired
    TmdbCollectJobConfig config;
    @Autowired
    JdbcTemplate jdbc;

    long same, added, removed, rentOnly, freshToday, watchaGone;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider, discover_seen, discover_run cascade");
        jdbc.update("insert into provider (id, name, display_priority, enabled) values (8, 'Netflix', 1, true), (97, 'Watcha', 2, true), (356, 'wavve', 3, true)");
        same = title(1, "2 days");
        added = title(2, "2 days");
        removed = title(3, "2 days");
        rentOnly = title(4, "2 days");
        freshToday = title(5, "1 hour");
        watchaGone = title(6, "2 days");
        // 넷플릭스 · 웨이브 목록은 끝까지 받았고, 왓챠 목록은 페이지 한도에 걸렸다
        jdbc.update("""
                insert into discover_run (provider_id, type, started_at, finished_at, complete) values
                (8, 'MOVIE', now() - interval '30 minutes', now() - interval '20 minutes', true),
                (356, 'MOVIE', now() - interval '30 minutes', now() - interval '20 minutes', true),
                (97, 'MOVIE', now() - interval '30 minutes', now() - interval '20 minutes', false)""");
        provider(same, 8, "FLATRATE");
        seen(same, 8);
        seen(added, 8);                               // 목록엔 있는데 저장된 넷플릭스 정보 없음 → 들어옴
        provider(removed, 8, "FLATRATE");             // 저장돼 있는데 목록에 없음 → 내려감
        jdbc.update("insert into discover_seen (title_id, provider_id, seen_at) values (?, 8, now() - interval '2 days')", removed);
        provider(rentOnly, 356, "RENT");              // 대여는 목록(구독만)에 원래 없다 → 바뀐 게 아님
        provider(freshToday, 8, "FLATRATE");          // 내려간 것 같지만 오늘 이미 상세를 받았다
        provider(watchaGone, 97, "FLATRATE");         // 왓챠 목록은 끝까지 못 받아 없어도 판단하지 않는다
    }

    @Test
    void 들어오거나_내려간_작품만() {
        assertThat(config.providerChanged()).containsExactlyInAnyOrder(added, removed);
    }

    @Test
    void 오래된_목록은_쓰지_않는다() {
        jdbc.update("update discover_run set finished_at = now() - interval '2 days'");
        assertThat(config.providerChanged()).isEmpty();
    }

    private long title(int tmdbId, String fetchedAgo) {
        return jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, detail_fetched_at) values ('MOVIE', ?, 't', now() - ?::interval) returning id
                """, Long.class, tmdbId, fetchedAgo);
    }

    private void provider(long titleId, int providerId, String monetization) {
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, ?, ?)", titleId, providerId, monetization);
    }

    private void seen(long titleId, int providerId) {
        jdbc.update("insert into discover_seen (title_id, provider_id) values (?, ?)", titleId, providerId);
    }
}
