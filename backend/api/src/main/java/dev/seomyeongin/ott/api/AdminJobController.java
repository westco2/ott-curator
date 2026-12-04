package dev.seomyeongin.ott.api;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.api.BatchHistory.ExecutionView;
import dev.seomyeongin.ott.ops.JobQueue;
import jakarta.validation.constraints.Positive;

/**
 * 수집 잡 관리 (HTTP Basic, ROLE_ADMIN). 웹 서버는 잡을 직접 실행하지 않는다: 요청을 큐에 넣고 작업 서버를 깨운다
 * → 응답은 요청(id · 대기 중), 진행은 GET /requests와 실행 목록으로.
 */
@RestController
@RequestMapping("/api/admin/jobs")
public class AdminJobController {

    private final JobQueue queue;
    private final BatchHistory history;

    public AdminJobController(JobQueue queue, BatchHistory history) {
        this.queue = queue;
        this.history = history;
    }

    @GetMapping
    public Map<String, List<ExecutionView>> list(@RequestParam(defaultValue = "5") int recent) {
        int n = Math.min(Math.max(recent, 1), 50);
        return JobQueue.JOBS.stream().sorted().collect(Collectors.toMap(name -> name, name -> history.recent(name, n),
                (a, b) -> a, java.util.LinkedHashMap::new));
    }

    /** 잡 실행 요청. limit: 처리할 최대 건수 (리뷰 분석 · 한줄평을 맛보기로 돌릴 때) */
    @PostMapping("/{jobName}")
    public ResponseEntity<JobQueue.View> start(@PathVariable String jobName, @RequestParam(required = false) @Positive Long limit) {
        return ResponseEntity.accepted().body(queue.enqueue(jobName, limit, null));
    }

    /** 실패하거나 중단된 실행을 멈춘 지점부터 이어서 */
    @PostMapping("/executions/{id}/restart")
    public ResponseEntity<JobQueue.View> restart(@PathVariable long id) {
        ExecutionView e = history.execution(id).orElseThrow(() -> new IllegalArgumentException("없는 실행: " + id));
        return ResponseEntity.accepted().body(queue.enqueue(e.jobName(), null, id));
    }

    /** 오늘 새벽 파이프라인을 처음부터 다시 (순서대로, 앞 잡이 끝나야 다음) */
    @PostMapping("/pipeline")
    public ResponseEntity<JobQueue.View> pipeline() {
        return ResponseEntity.accepted().body(queue.enqueue(JobQueue.PIPELINE, null, null));
    }

    /** 잡 요청 목록 */
    @GetMapping("/requests")
    public List<JobQueue.View> requests(@RequestParam(defaultValue = "10") int recent) {
        return queue.recent(Math.min(recent, 100));
    }

    /** 최근 새벽 파이프라인 */
    @GetMapping("/pipeline")
    public List<Map<String, Object>> pipelineRuns(@RequestParam(defaultValue = "7") int recent) {
        return history.pipelineRuns(Math.min(recent, 60));
    }

    @GetMapping("/executions/{id}")
    public ResponseEntity<ExecutionView> execution(@PathVariable long id) {
        return ResponseEntity.of(history.execution(id));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> notFound(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
    }
}
