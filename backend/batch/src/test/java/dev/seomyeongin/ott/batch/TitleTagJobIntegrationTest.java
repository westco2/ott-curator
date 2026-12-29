package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.review.LlmRequest;
import dev.seomyeongin.ott.review.OllamaLlm;
import dev.seomyeongin.ott.tagging.TagSuggestions;
import dev.seomyeongin.ott.tagging.TagSuggestions.Item;

/** LLM 태깅 잡을 실제 Postgres에서 돌린다. LLM만 가짜로 바꾼다. */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class TitleTagJobIntegrationTest {

    @MockitoBean
    OllamaLlm local;

    @Autowired
    JobRunService jobs;
    @Autowired
    JdbcTemplate jdbc;

    long onOtt;
    long notOnOtt;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, provider cascade");
        jdbc.update("delete from tag where code in ('christmas', 'mood_cozy', 'watch_family', 'miniseries', 'off_tag')");
        jdbc.update("""
                insert into tag (code, name_ko, category, active) values
                ('christmas', '크리스마스', 'OCCASION', true), ('mood_cozy', '잔잔한 힐링', 'MOOD', true),
                ('watch_family', '가족과 함께', 'AUDIENCE', true), ('miniseries', '미니시리즈', 'FORMAT', true),
                ('off_tag', '꺼진 태그', 'THEME', false)
                """);
        jdbc.update("insert into provider (id, name, display_priority, enabled) values (8, 'Netflix', 1, true)");
        onOtt = title(1, "크리스마스의 기적");
        notOnOtt = title(2, "볼 곳 없는 작품");
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", onOtt);
        // TMDB 키워드로 이미 붙은 태그는 LLM이 다시 골라도 두 번 넣지 않는다
        jdbc.update("insert into title_tag (title_id, tag_id, source, weight) select ?, id, 'TMDB_KEYWORD', 1 from tag where code = 'christmas'",
                onOtt);

        given(local.generate(any())).willReturn(new TagSuggestions(List.of(
                new Item("christmas", 0.95),
                new Item("mood_cozy", 0.8),
                new Item("miniseries", 1.0),       // 영화라서 규칙(TagRules)이 지운다
                new Item("watch_family", 0.4),     // 확신도가 낮아 버린다
                new Item("not_in_list", 0.9),      // 목록에 없는 code
                new Item("off_tag", 0.9))));       // 꺼진 태그
    }

    private long title(int tmdbId, String name) {
        return jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, overview, tmdb_popularity, detail_fetched_at)
                values ('MOVIE', ?, ?, '눈 내리는 크리스마스 이브, 가족이 다시 모인다', 10, now()) returning id
                """, Long.class, tmdbId, name);
    }

    @Test
    void OTT에_있는_작품만_목록_안의_확신도_높은_태그를_붙이고_같은_입력이면_다시_묻지_않는다() throws Exception {
        assertThat(jobs.runAndWait(TitleTagJobConfig.JOB_NAME, null).getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(tags(onOtt)).containsExactlyInAnyOrderEntriesOf(Map.of("christmas", "TMDB_KEYWORD", "mood_cozy", "LLM"));
        assertThat(tags(notOnOtt)).isEmpty();
        assertThat(jdbc.queryForObject("select weight from title_tag where source = 'LLM'", Float.class)).isEqualTo(0.8f);

        @SuppressWarnings({ "unchecked", "rawtypes" })
        ArgumentCaptor<LlmRequest<TagSuggestions>> request = ArgumentCaptor.forClass((Class) LlmRequest.class);
        verify(local, times(1)).generate(request.capture());
        assertThat(request.getValue().system()).contains("christmas = 크리스마스").doesNotContain("off_tag");
        assertThat(request.getValue().user()).contains("제목: 크리스마스의 기적").contains("이미 붙은 태그: christmas");

        // 같은 입력: LLM을 다시 부르지 않는다
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, null);
        verify(local, times(1)).generate(any());

        // 줄거리가 바뀌면 다시 붙인다 (예전 LLM 태그는 지우고 새로)
        given(local.generate(any())).willReturn(new TagSuggestions(List.of(new Item("watch_family", 0.9))));
        jdbc.update("update title set overview = '다른 줄거리', updated_at = now() + interval '1 second' where id = ?", onOtt);
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, null);
        assertThat(tags(onOtt)).containsExactlyInAnyOrderEntriesOf(Map.of("christmas", "TMDB_KEYWORD", "watch_family", "LLM"));
        assertThat(jdbc.queryForObject("select tag_count from title_tag_run where title_id = ?", Integer.class, onOtt)).isEqualTo(1);
    }

    @Test
    void 정보가_그대로인_작품은_묻지_않고_넘어가_바뀐_작품이_밀리지_않는다() throws Exception {
        long changed = title(3, "덜 알려진 작품");
        jdbc.update("update title set tmdb_popularity = 1 where id = ?", changed);
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", changed);
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, null);
        verify(local, times(2)).generate(any());

        // 며칠 뒤 상세를 다시 받았다. 인기 작품은 그대로이고 덜 알려진 작품만 줄거리가 바뀌었다
        jdbc.update("update title set updated_at = now() + interval '1 second'");
        jdbc.update("update title set overview = '다른 줄거리' where id = ?", changed);
        Thread.sleep(1100);
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, 1L);
        verify(local, times(3)).generate(any());   // 한 편만 물을 수 있어도 바뀐 작품에게 쓴다
        assertThat(jdbc.queryForObject("""
                select count(*) from title_tag_run r join title t on t.id = r.title_id where r.tagged_at < t.updated_at
                """, Integer.class)).isZero();     // 둘 다 다음 실행의 대상에서 빠진다
    }

    @Test
    void 한_번에_물을_수를_넘는_작품은_다음_실행에서_묻는다() throws Exception {
        jdbc.update("insert into title_provider (title_id, provider_id, monetization) values (?, 8, 'FLATRATE')", notOnOtt);
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, 1L);
        verify(local, times(1)).generate(any());
        jobs.runAndWait(TitleTagJobConfig.JOB_NAME, 1L);
        verify(local, times(2)).generate(any());
        assertThat(jdbc.queryForObject("select count(*) from title_tag_run", Integer.class)).isEqualTo(2);
    }

    private Map<String, String> tags(long titleId) {
        Map<String, String> out = new java.util.HashMap<>();
        jdbc.query("select tag.code, tt.source from title_tag tt join tag on tag.id = tt.tag_id where tt.title_id = ?",
                rs -> { out.put(rs.getString(1), rs.getString(2)); }, titleId);
        return out;
    }
}
