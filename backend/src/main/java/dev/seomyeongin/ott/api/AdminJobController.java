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

import dev.seomyeongin.ott.batch.JobRunService;

/** 수집 잡 관리 (HTTP Basic, ROLE_ADMIN) */
@RestController
@RequestMapping("/api/admin/jobs")
public class AdminJobController {

    private final JobRunService jobs;

    public AdminJobController(JobRunService jobs) {
        this.jobs = jobs;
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

    @PostMapping("/{jobName}")
    public ResponseEntity<ExecutionView> start(@PathVariable String jobName,
            @org.springframework.web.bind.annotation.RequestParam(required = false) @jakarta.validation.constraints.Positive Long limit)
            throws Exception {
        return ResponseEntity.accepted().body(ExecutionView.of(jobs.start(jobName, limit)));
    }

    @PostMapping("/executions/{id}/restart")
    public ResponseEntity<ExecutionView> restart(@PathVariable long id) throws Exception {
        return ResponseEntity.accepted().body(ExecutionView.of(jobs.restart(id)));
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
