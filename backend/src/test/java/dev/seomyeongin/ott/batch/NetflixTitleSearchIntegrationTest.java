package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverItem;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverPage;

/** 넷플릭스 TOP 10 제목 → TMDB 작품: 흔한 제목은 검색 2페이지 이후에 있을 수 있다 */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class NetflixTitleSearchIntegrationTest {

    @Autowired
    NetflixTop10JobConfig config;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    TmdbClient tmdb;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider cascade");
        jdbc.update("insert into provider (id, name, display_priority, enabled) values (8, 'Netflix', 1, true)");
        long id = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, detail_fetched_at) values ('MOVIE', 572195, '더러운 돈에 손대지 마라', now())
                returning id""", Long.class);
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", id);
    }

    private static DiscoverPage page(int page, int totalPages, int firstId, int count) {
        List<DiscoverItem> items = IntStream.range(0, count).mapToObj(i -> new DiscoverItem(firstId + i, "Dirty Money", null, null, 1)).toList();
        return new DiscoverPage(page, totalPages, totalPages * 20, items);
    }

    @Test
    void 첫_페이지에_없으면_다음_페이지에서_찾는다() {
        when(tmdb.search(TitleType.MOVIE, "Dirty Money", 1)).thenReturn(page(1, 2, 1, 20));
        when(tmdb.search(TitleType.MOVIE, "Dirty Money", 2)).thenReturn(new DiscoverPage(2, 2, 40,
                List.of(new DiscoverItem(99, "Dirty Money", null, null, 1), new DiscoverItem(572195, "Dirty Money", null, null, 1))));
        assertThat(config.searchTmdb("FILMS", "Dirty Money")).contains(572195);
    }

    @Test
    void 넷플릭스_작품이_없으면_마지막_페이지까지만_보고_다음_주에() {
        when(tmdb.search(TitleType.MOVIE, "Nothing", 1)).thenReturn(page(1, 1, 1, 3));
        assertThat(config.searchTmdb("FILMS", "Nothing")).isEmpty();
        verify(tmdb, never()).search(eq(TitleType.MOVIE), anyString(), eq(2));

        when(tmdb.search(eq(TitleType.MOVIE), eq("Many"), anyInt())).thenAnswer(a -> page(a.getArgument(2), 9, 1000, 20));
        assertThat(config.searchTmdb("FILMS", "Many")).isEmpty();
        verify(tmdb, never()).search(TitleType.MOVIE, "Many", NetflixTop10JobConfig.SEARCH_PAGES + 1);
    }
}
