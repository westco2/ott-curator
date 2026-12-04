package dev.seomyeongin.ott.ops;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 잡 실행 요청 큐 (job_request). 웹 서버는 관리 API 요청을 여기 넣고 작업 서버를 깨운다. 꺼내서 실행하는 건 작업 서버
 * (JobRequestProcessor). 웹 서버는 배치 코드를 모르므로 잡 이름은 여기 목록으로 확인한다 (작업 서버 테스트가 실제 잡과 맞는지 본다).
 */
@Component
public class JobQueue {

    /** 새벽 파이프라인 전체를 다시 */
    public static final String PIPELINE = "pipeline";
    /** 작업 서버에 있는 잡 */
    public static final List<String> JOBS = List.of("tmdbCollectJob", "imdbRatingsJob", "normalizeJob", "netflixTop10Job",
            "reviewAnalyzeJob", "titleSummaryJob", "titleTagJob", "titleEmbedJob", "wikidataAwardsJob");

    private static final Logger log = LoggerFactory.getLogger(JobQueue.class);

    public record View(long id, String jobName, Long maxItems, Long restartExecutionId, OffsetDateTime requestedAt,
            OffsetDateTime pickedAt, OffsetDateTime finishedAt, Long executionId, String status, String error) {
    }

    private final JdbcClient jdbc;
    private final List<String> wakeCommand;

    public JobQueue(JdbcClient jdbc, @Value("${ott.worker.wake-command:}") String wakeCommand) {
        this.jdbc = jdbc;
        this.wakeCommand = wakeCommand == null || wakeCommand.isBlank() ? List.of() : List.of(wakeCommand.trim().split("\\s+"));
    }

    /** 요청을 넣고 작업 서버를 깨운다. restartExecutionId가 있으면 그 실행을 멈춘 지점부터 이어서 */
    public View enqueue(String jobName, Long maxItems, Long restartExecutionId) {
        if (!PIPELINE.equals(jobName) && !JOBS.contains(jobName)) {
            throw new IllegalArgumentException("없는 잡: " + jobName + " (가능: " + JOBS + ")");
        }
        long id = jdbc.sql("insert into job_request (job_name, max_items, restart_execution_id) values (?, ?, ?) returning id")
                .params(jobName, maxItems, restartExecutionId).query(Long.class).single();
        wake();
        return find(id);
    }

    /** launchctl kickstart … : 꺼져 있으면 켜고, 이미 돌고 있으면 아무 일도 없다 */
    void wake() {
        if (wakeCommand.isEmpty()) {
            return;
        }
        try {
            Process p = new ProcessBuilder(wakeCommand).redirectErrorStream(true).start();
            if (!p.waitFor(10, TimeUnit.SECONDS) || p.exitValue() != 0) {
                log.warn("작업 서버를 깨우지 못했어요: {}", new String(p.getInputStream().readAllBytes()).strip());
            }
        } catch (Exception e) {
            log.warn("작업 서버를 깨우지 못했어요: {}", e.getMessage());
        }
    }

    public View find(long id) {
        return recent(1, id).stream().findFirst().orElseThrow();
    }

    public List<View> recent(int count) {
        return recent(count, null);
    }

    private List<View> recent(int count, Long id) {
        return jdbc.sql("""
                select id, job_name, max_items, restart_execution_id, requested_at, picked_at, finished_at, execution_id, status, error
                from job_request where (cast(:id as bigint) is null or id = :id) order by id desc limit :n""")
                .param("id", id).param("n", count)
                .query((rs, i) -> new View(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), (Long) rs.getObject(4),
                        rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class),
                        rs.getObject(7, OffsetDateTime.class), (Long) rs.getObject(8), rs.getString(9), rs.getString(10)))
                .list();
    }
}
