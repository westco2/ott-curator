package dev.seomyeongin.ott.api;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.jdbc.core.simple.JdbcClient;

import dev.seomyeongin.ott.batch.JobRunService;
import dev.seomyeongin.ott.ops.AppRole;
import dev.seomyeongin.ott.ops.JobRequests;
import dev.seomyeongin.ott.ops.NightlyPipeline;

/** 수집 잡 관리 (HTTP Basic, ROLE_ADMIN) */
@RestController
@RequestMapping("/api/admin/jobs")
public class AdminJobController {

    private final JobRunService jobs;
    private final AppRole role;
    private final JobRequests requests;
    private final NightlyPipeline nightly;
    private final JdbcClient jdbc;

    public AdminJobController(JobRunService jobs, AppRole role, JobRequests requests, NightlyPipeline nightly, JdbcClient jdbc) {
        this.jobs = jobs;
        this.role = role;
        this.requests = requests;
        this.nightly = nightly;
        this.jdbc = jdbc;
    }

    public record StepView(String name, String status, long readCount, long writeCount, long filterCount,
            long skipCount, LocalDateTime startTime, LocalDateTime endTime) {
    }

    public record ExecutionView(long id, String jobName, String status, String exitCode, String exitDescription,
            LocalDateTime startTime, LocalDateTime endTime, List<StepView> steps) {

        static ExecutionView of(JobExecution e) {
            List<StepView> steps = e.getStepExecutions().stream()
                    .sorted((a, b) -> Long.compare(a.getId(), b.getId()))
                    .map(ExecutionView::step)
                    .toList();
            String description = e.getExitStatus().getExitDescription();
            return new ExecutionView(e.getId(), e.getJobInstance().getJobName(), e.getStatus().name(),
                    e.getExitStatus().getExitCode(),
                    description.length() > 500 ? description.substring(0, 500) + "…" : description,
                    e.getStartTime(), e.getEndTime(), steps);
        }

        private static StepView step(StepExecution s) {
            return new StepView(s.getStepName(), s.getStatus().name(), s.getReadCount(), s.getWriteCount(),
                    s.getFilterCount(), s.getSkipCount(), s.getStartTime(), s.getEndTime());
        }
    }

    @GetMapping
    public Map<String, List<ExecutionView>> list(@RequestParam(defaultValue = "5") int recent) {
        return jobs.jobNames().stream().sorted().collect(Collectors.toMap(name -> name,
                name -> jobs.recentExecutions(name, recent).stream().map(ExecutionView::of).toList(),
                (a, b) -> a, java.util.LinkedHashMap::new));
    }

    /**
     * 잡 실행. 웹 서버(WEB)면 요청만 넣고 작업 서버가 실행한다 → 응답은 요청(id · QUEUED), 진행은 GET /requests와 실행 목록으로.
     * 한 서버(ALL)면 바로 실행하고 실행 정보를 돌려준다.
     */
    @PostMapping("/{jobName}")
    public ResponseEntity<?> start(@PathVariable String jobName,
            @org.springframework.web.bind.annotation.RequestParam(required = false) @jakarta.validation.constraints.Positive Long limit)
            throws Exception {
        if (role == AppRole.WEB) {
            return ResponseEntity.accepted().body(requests.enqueue(jobName, limit, null));
        }
        return ResponseEntity.accepted().body(ExecutionView.of(jobs.start(jobName, limit)));
    }

    @PostMapping("/executions/{id}/restart")
    public ResponseEntity<?> restart(@PathVariable long id) throws Exception {
        if (role == AppRole.WEB) {
            if (jobs.execution(id) == null) {
                throw new IllegalArgumentException("없는 실행: " + id);
            }
            return ResponseEntity.accepted().body(requests.enqueue(jobs.execution(id).getJobInstance().getJobName(), null, id));
        }
        return ResponseEntity.accepted().body(ExecutionView.of(jobs.restart(id)));
    }

    /** 오늘 새벽 파이프라인을 처음부터 다시 (순서대로, 앞 잡이 끝나야 다음) */
    @PostMapping("/pipeline")
    public ResponseEntity<?> pipeline() {
        if (role == AppRole.WEB) {
            return ResponseEntity.accepted().body(requests.enqueue(JobRequests.PIPELINE, null, null));
        }
        Thread.ofVirtual().name("pipeline").start(() -> nightly.rerun(java.time.LocalDate.now()));
        return ResponseEntity.accepted().body(Map.of("status", "STARTED", "jobs", nightly.jobsFor(java.time.LocalDate.now())));
    }

    /** 잡 요청 목록 (웹 · 작업 서버로 나눠 돌릴 때) */
    @GetMapping("/requests")
    public List<JobRequests.View> requests(@RequestParam(defaultValue = "10") int recent) {
        return requests.recent(Math.min(recent, 100));
    }

    /** 최근 새벽 파이프라인 */
    @GetMapping("/pipeline")
    public List<Map<String, Object>> pipelineRuns(@RequestParam(defaultValue = "7") int recent) {
        return jdbc.sql("select day, started_at, finished_at, done, failed from pipeline_run order by day desc limit ?")
                .param(Math.min(recent, 60)).query((rs, i) -> {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("day", rs.getObject(1, java.time.LocalDate.class));
                    m.put("startedAt", rs.getObject(2, java.time.OffsetDateTime.class));
                    m.put("finishedAt", rs.getObject(3, java.time.OffsetDateTime.class));
                    m.put("done", List.of((String[]) rs.getArray(4).getArray()));
                    m.put("failed", List.of((String[]) rs.getArray(5).getArray()));
                    return m;
                }).list();
    }

    @GetMapping("/executions/{id}")
    public ResponseEntity<ExecutionView> execution(@PathVariable long id) {
        JobExecution e = jobs.execution(id);
        return e == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(ExecutionView.of(e));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> notFound(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({ IllegalStateException.class,
            org.springframework.batch.core.launch.JobExecutionAlreadyRunningException.class,
            org.springframework.batch.core.launch.JobRestartException.class,
            org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException.class })
    ResponseEntity<Map<String, String>> conflict(Exception e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
    }
}
