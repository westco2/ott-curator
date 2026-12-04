package dev.seomyeongin.ott.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.api.HomeRows;
import dev.seomyeongin.ott.batch.JobRunService;

/** 새벽 파이프라인 · 잡 요청 · 홈 캐시 신호 (잡 실행 자체는 가짜) */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.worker.run-on-start=false", "ott.schedule.pipeline-at=04:00" })
@Import(TestcontainersConfiguration.class)
class WorkerIntegrationTest {

    static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
    static final Set<String> NAMES = Set.of("tmdbCollectJob", "imdbRatingsJob", "normalizeJob", "netflixTop10Job",
            "reviewAnalyzeJob", "titleSummaryJob", "titleEmbedJob", "wikidataAwardsJob");

    @MockitoBean
    JobRunService jobs;
    @MockitoSpyBean
    HomeRows home;
    @Autowired
    NightlyPipeline pipeline;
    @Autowired
    JobRequests requests;
    @Autowired
    HomeChangeSignal signal;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    DataSource dataSource;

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

        JobRequests.View queued = requests.enqueue("reviewAnalyzeJob", 50L, null);
        assertThat(queued.pickedAt()).isNull();
        assertThat(requests.processNext()).isTrue();
        assertThat(requests.processNext()).isFalse();

        JobRequests.View done = requests.find(queued.id());
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.executionId()).isEqualTo(started.getId());
        verify(jobs).awaitIdle("reviewAnalyzeJob");   // 같은 잡이 돌고 있으면 기다렸다가
    }

    @Test
    void 없는_잡은_요청을_받지_않는다() {
        assertThatThrownBy(() -> requests.enqueue("nope", null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 다른_서버의_신호를_받으면_홈_캐시를_비운다() throws Exception {
        Thread listener = Thread.ofVirtual().start(signal::listen);
        try {
            verify(home, timeout(5_000)).evict();   // 붙자마자 한 번 (그사이 놓친 신호 대비)
            org.mockito.Mockito.clearInvocations(home);
            Thread.sleep(500);
            try (Connection other = dataSource.getConnection()) {
                other.createStatement().execute("notify " + HomeChangeSignal.CHANNEL);
            }
            verify(home, timeout(15_000)).evict();
        } finally {
            signal.destroy();
            listener.interrupt();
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
