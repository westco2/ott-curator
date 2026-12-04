package dev.seomyeongin.ott.ops;

import java.time.LocalDate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.batch.JobRunService;

/**
 * 작업 서버: 잡 요청 큐(job_request)에서 하나씩 꺼내 끝날 때까지 실행한다
 * (한 번에 하나 → 긴 재분석과 새벽 파이프라인이 겹치지 않는다).
 */
@Component
public class JobRequestProcessor {

    private static final Logger log = LoggerFactory.getLogger(JobRequestProcessor.class);

    record Request(long id, String jobName, Long maxItems, Long restartExecutionId) {
    }

    private final JdbcClient jdbc;
    private final JobRunService jobs;
    private final NightlyPipeline pipeline;
    private final HomeChangePublisher home;
    private final Notifier notifier;

    public JobRequestProcessor(JdbcClient jdbc, JobRunService jobs, NightlyPipeline pipeline, HomeChangePublisher home,
            Notifier notifier) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.home = home;
        this.notifier = notifier;
    }

    /** 가장 오래된 요청 하나를 끝날 때까지 실행. 처리했으면 true */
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
            if (JobQueue.PIPELINE.equals(r.jobName())) {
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
}
