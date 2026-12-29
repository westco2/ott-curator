package dev.seomyeongin.ott.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.batch.JobRunService;
import dev.seomyeongin.ott.review.OllamaLlm;

/** 새벽 파이프라인 · 잡 요청 · 홈 캐시 신호 (잡 실행 자체는 가짜) */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.worker.run-on-start=false", "ott.schedule.pipeline-at=04:00" })
@Import(TestcontainersConfiguration.class)
class WorkerIntegrationTest {

    static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
    static final Set<String> NAMES = Set.of("tmdbCollectJob", "imdbRatingsJob", "normalizeJob", "netflixTop10Job",
            "reviewAnalyzeJob", "titleSummaryJob", "titleEmbedJob", "wikidataAwardsJob");

    @MockitoBean
    JobRunService jobs;
    @MockitoBean
    DbBackup backup;       // 따로 정하지 않으면 꺼져 있다
    @MockitoBean
    Notifier notifier;
    @MockitoBean
    OllamaLlm ollama;
    @Autowired
    NightlyPipeline pipeline;
    @Autowired
    JobQueue queue;
    @Autowired
    JobRequestProcessor requests;
    @Autowired
    List<Job> jobBeans;
    @Autowired
    HomeChangePublisher publisher;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    javax.sql.DataSource dataSource;

    final List<String> ran = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("truncate pipeline_run, job_request");
        when(jobs.jobNames()).thenReturn(NAMES);
        when(jobs.runAndWait(anyString(), isNull())).thenAnswer(inv -> {
            String name = inv.getArgument(0);
            ran.add(name);
            return execution(name.equals("imdbRatingsJob") ? BatchStatus.FAILED : BatchStatus.COMPLETED);
        });
    }

    @Test
    void 정해진_순서대로_돌고_하나가_실패해도_나머지는_돈다() {
        pipeline.run(MONDAY);
        assertThat(ran).containsExactly("tmdbCollectJob", "imdbRatingsJob", "normalizeJob", "netflixTop10Job",
                "reviewAnalyzeJob", "titleSummaryJob", "titleEmbedJob");
        assertThat(jdbc.queryForObject("select array_to_string(failed, ',') from pipeline_run where day = ?", String.class, MONDAY))
                .isEqualTo("imdbRatingsJob");
        assertThat(jdbc.queryForObject("select finished_at is not null from pipeline_run where day = ?", Boolean.class, MONDAY)).isTrue();
    }

    @Test
    void 백업을_맨_앞에서_하고_결과를_알림에_붙인다() throws Exception {
        when(backup.enabled()).thenReturn(true);
        when(backup.run()).thenAnswer(inv -> {
            ran.add("backup");
            return "228MB, 백업 3개 보관";
        });
        pipeline.run(MONDAY);
        assertThat(ran).startsWith("backup", "tmdbCollectJob");
        assertThat(jdbc.queryForObject("select done[1] from pipeline_run where day = ?", String.class, MONDAY)).isEqualTo(DbBackup.NAME);
        assertThat(sent().getValue()).contains("dbBackup").contains("(228MB, 백업 3개 보관)");

        ran.clear();
        pipeline.run(MONDAY);   // 이어서 돌 때는 다시 하지 않는다 (잡들이 바꾸기 전 백업이 이미 있다)
        assertThat(ran).containsExactly("imdbRatingsJob");
    }

    @Test
    void 백업이_실패해도_나머지는_돌고_실패로_알린다() throws Exception {
        when(backup.enabled()).thenReturn(true);
        when(backup.run()).thenThrow(new java.io.IOException("종료 코드 1 디스크가 꽉 참"));
        pipeline.run(MONDAY);
        assertThat(ran).hasSize(7);
        assertThat(jdbc.queryForObject("select array_to_string(failed, ',') from pipeline_run where day = ?", String.class, MONDAY))
                .isEqualTo("dbBackup,imdbRatingsJob");
        verify(notifier).send(startsWith("새벽 작업 일부 실패"), contains("디스크가 꽉 참"));
    }

    @Test
    void 건너뛴_항목과_밀린_재판정은_완료여도_확인할_것으로_알린다() throws Exception {
        JobExecution skipped = execution(BatchStatus.COMPLETED);
        StepExecution step = mock(StepExecution.class);
        when(step.getSkipCount()).thenReturn(7L);
        when(skipped.getStepExecutions()).thenReturn(List.of(step));
        JobExecution fine = execution(BatchStatus.COMPLETED);
        when(jobs.runAndWait(anyString(), isNull())).thenReturn(fine);
        when(jobs.runAndWait("reviewAnalyzeJob", null)).thenReturn(skipped);
        when(ollama.problem(anyString())).thenReturn(Optional.of("모델 없음"));
        jdbc.execute("truncate title cascade");
        jdbc.update("insert into title (id, type, tmdb_id, title_ko) values (1, 'MOVIE', 1, '기생충')");
        jdbc.update("insert into review_raw (id, title_id, source, external_id, content, content_hash) values (1, 1, 'TMDB', 'r1', 'x', 'h')");
        jdbc.update("""
                insert into review_analysis (review_id, content_hash, sentiment, score, confidence, model, prompt_version, escalation)
                values (1, 'h', 'POSITIVE', 0.5, 0.4, 'gemma4:26b', 1, 'PENDING')
                """);

        pipeline.run(MONDAY);

        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(title.capture(), body.capture());
        assertThat(title.getValue()).startsWith("새벽 작업 완료 · 확인할 것 2");
        assertThat(body.getValue()).contains("확인: reviewAnalyzeJob이(가) 7건을 처리하지 못하고 건너뜀",
                "확인: 리뷰 재판정 1개가 밀려 있음 · 모델 없음", "완료: tmdbCollectJob");
        jdbc.execute("truncate title cascade");
    }

    private ArgumentCaptor<String> sent() {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(anyString(), body.capture());
        return body;
    }

    @Test
    void 일요일엔_수상_기록을_맨_앞에() {
        assertThat(pipeline.jobsFor(MONDAY.minusDays(1))).first().isEqualTo("wikidataAwardsJob");
        assertThat(pipeline.jobsFor(MONDAY)).doesNotContain("wikidataAwardsJob");
    }

    @Test
    void 중간에_꺼졌으면_끝낸_잡은_건너뛰고_실패한_잡부터_이어서() {
        jdbc.update("insert into pipeline_run (day, done, failed) values (?, '{tmdbCollectJob,normalizeJob}', '{imdbRatingsJob}')", MONDAY);
        pipeline.run(MONDAY);
        assertThat(ran).containsExactly("imdbRatingsJob", "netflixTop10Job", "reviewAnalyzeJob", "titleSummaryJob", "titleEmbedJob");
        assertThat(jdbc.queryForObject("select cardinality(failed) from pipeline_run where day = ?", Integer.class, MONDAY)).isEqualTo(1);
    }

    @Test
    void 시작_시각이_지났고_오늘_아직_안_끝났을_때만_차례() {
        assertThat(pipeline.due(MONDAY.atTime(3, 59))).isFalse();
        assertThat(pipeline.due(MONDAY.atTime(4, 0))).isTrue();
        assertThat(pipeline.due(MONDAY.atTime(13, 0))).isTrue();   // 새벽에 꺼져 있었으면 켜질 때 따라잡는다
        jdbc.update("insert into pipeline_run (day) values (?)", MONDAY);
        assertThat(pipeline.due(MONDAY.atTime(13, 0))).isTrue();   // 시작만 하고 못 끝냄 → 이어서
        jdbc.update("update pipeline_run set finished_at = now() where day = ?", MONDAY);
        assertThat(pipeline.due(MONDAY.atTime(13, 0))).isFalse();
        assertThat(pipeline.due(LocalDateTime.of(MONDAY.plusDays(1), java.time.LocalTime.of(4, 1)))).isTrue();
    }

    @Test
    void 잡_요청은_하나씩_꺼내_끝까지_실행하고_결과를_남긴다() throws Exception {
        JobExecution started = execution(BatchStatus.STARTED);
        when(jobs.start("reviewAnalyzeJob", 50L)).thenReturn(started);
        JobExecution finished = execution(BatchStatus.COMPLETED);
        when(jobs.await(any())).thenReturn(finished);

        JobQueue.View queued = queue.enqueue("reviewAnalyzeJob", 50L, null);
        assertThat(queued.pickedAt()).isNull();
        assertThat(requests.processNext()).isTrue();
        assertThat(requests.processNext()).isFalse();

        JobQueue.View done = queue.find(queued.id());
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.executionId()).isEqualTo(started.getId());
        verify(jobs).awaitIdle("reviewAnalyzeJob");   // 같은 잡이 돌고 있으면 기다렸다가
    }

    @Test
    void 없는_잡은_요청을_받지_않는다() {
        assertThatThrownBy(() -> queue.enqueue("nope", null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 웹_서버가_아는_잡_목록이_실제_잡과_같다() {
        // 웹 서버는 배치 코드 없이 JobQueue.JOBS로 요청을 확인한다 → 잡을 더하거나 빼면 여기서 걸린다
        assertThat(jobBeans).extracting(Job::getName).containsExactlyInAnyOrderElementsOf(JobQueue.JOBS);
    }

    @Test
    void 홈_변경_신호를_보낸다() throws Exception {
        // 받는 쪽(웹 서버 HomeChangeListener)은 api 모듈 테스트에서 본다
        try (java.sql.Connection c = dataSource.getConnection(); java.sql.Statement st = c.createStatement()) {
            st.execute("listen " + HomeChange.CHANNEL);
            publisher.publish();
            org.postgresql.PGNotification[] got = c.unwrap(org.postgresql.PGConnection.class).getNotifications(5_000);
            assertThat(got).isNotEmpty();
            assertThat(got[0].getName()).isEqualTo(HomeChange.CHANNEL);
        }
    }

    private static long nextId = 100;

    private static JobExecution execution(BatchStatus status) {
        JobExecution e = mock(JobExecution.class);
        when(e.getId()).thenReturn(nextId++);
        when(e.getStatus()).thenReturn(status);
        when(e.getExitStatus()).thenReturn(status == BatchStatus.COMPLETED ? ExitStatus.COMPLETED : ExitStatus.FAILED);
        return e;
    }
}
