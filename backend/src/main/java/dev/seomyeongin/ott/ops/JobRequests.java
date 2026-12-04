package dev.seomyeongin.ott.ops;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.batch.JobRunService;

/**
 * 잡 실행 요청 (job_request). 웹 서버(WEB)는 관리 API 요청을 여기 넣고 작업 서버를 깨운다.
 * 작업 서버는 하나씩 꺼내 끝날 때까지 실행한다 (한 번에 하나 → 긴 재분석과 새벽 파이프라인이 겹치지 않는다).
 */
@Component
public class JobRequests {

    public static final String PIPELINE = "pipeline";
    private static final Logger log = LoggerFactory.getLogger(JobRequests.class);

    public record Request(long id, String jobName, Long maxItems, Long restartExecutionId) {
    }

    public record View(long id, String jobName, Long maxItems, Long restartExecutionId, OffsetDateTime requestedAt,
            OffsetDateTime pickedAt, OffsetDateTime finishedAt, Long executionId, String status, String error) {
    }

    private final JdbcClient jdbc;
    private final JobRunService jobs;
    private final NightlyPipeline pipeline;
    private final HomeChangeSignal home;
    private final Notifier notifier;
    private final List<String> wakeCommand;

    public JobRequests(JdbcClient jdbc, JobRunService jobs, NightlyPipeline pipeline, HomeChangeSignal home, Notifier notifier,
            @Value("${ott.worker.wake-command:}") String wakeCommand) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.home = home;
        this.notifier = notifier;
        this.wakeCommand = wakeCommand == null || wakeCommand.isBlank() ? List.of() : List.of(wakeCommand.trim().split("\\s+"));
    }

    /** 요청을 넣고 작업 서버를 깨운다 */
    public View enqueue(String jobName, Long maxItems, Long restartExecutionId) {
        if (restartExecutionId == null && !PIPELINE.equals(jobName) && !jobs.jobNames().contains(jobName)) {
            throw new IllegalArgumentException("없는 잡: " + jobName + " (가능: " + jobs.jobNames() + ")");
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

    /** 작업 서버: 가장 오래된 요청 하나를 끝날 때까지 실행. 처리했으면 true */
    public boolean processNext() {
        Request r = jdbc.sql("""
                update job_request set picked_at = now()
                where id = (select id from job_request where picked_at is null order by id limit 1 for update skip locked)
                returning id, job_name, max_items, restart_execution_id""")
                .query((rs, i) -> new Request(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), (Long) rs.getObject(4)))
                .optional().orElse(null);
        if (r == null) {
            return false;
        }
        log.info("잡 요청 #{} 실행: {}", r.id(), r.restartExecutionId() != null ? "재시작 " + r.restartExecutionId() : r.jobName());
        try {
            String status;
            if (PIPELINE.equals(r.jobName())) {
                pipeline.rerun(LocalDate.now());
                status = "COMPLETED";
            } else {
                JobExecution started = r.restartExecutionId() != null ? jobs.restart(r.restartExecutionId())
                        : startWhenIdle(r.jobName(), r.maxItems());
                jdbc.sql("update job_request set execution_id = ? where id = ?").params(started.getId(), r.id()).update();
                status = jobs.await(started).getStatus().name();
                home.publish();
            }
            jdbc.sql("update job_request set status = ?, finished_at = now() where id = ?").params(status, r.id()).update();
            if (!"COMPLETED".equals(status)) {
                notifier.send("잡 " + status, "요청 #" + r.id() + " " + r.jobName());
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            jdbc.sql("update job_request set status = 'ERROR', error = ?, finished_at = now() where id = ?")
                    .params(String.valueOf(e.getMessage()), r.id()).update();
            notifier.send("잡 요청 실패", "요청 #" + r.id() + " " + r.jobName() + ": " + e.getMessage());
        }
        return true;
    }

    private JobExecution startWhenIdle(String jobName, Long maxItems) throws Exception {
        jobs.awaitIdle(jobName);
        return jobs.start(jobName, maxItems);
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
