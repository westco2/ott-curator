package dev.seomyeongin.ott.batch;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** 수집 잡 실행 · 재시작 · 조회. 관리 API와 스케줄러가 함께 쓴다. */
@Service
public class JobRunService {

    private final Map<String, Job> jobs;
    private final JobOperator jobOperator;
    private final JobRepository jobRepository;
    private final JdbcClient jdbc;
    /** 끝나길 기다릴 때 확인 간격 */
    static long pollMs = 3_000;

    public JobRunService(List<Job> jobs, JobOperator jobOperator, JobRepository jobRepository, JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.jobs = jobs.stream().collect(Collectors.toMap(Job::getName, Function.identity()));
        this.jobOperator = jobOperator;
        this.jobRepository = jobRepository;
    }

    public java.util.Set<String> jobNames() {
        return jobs.keySet();
    }

    /** 새 실행을 시작한다 (비동기). 같은 잡이 이미 돌고 있으면 예외. */
    public JobExecution start(String jobName) throws Exception {
        return start(jobName, null);
    }

    /** limit: 처리할 최대 건수 (리뷰 분석 · 한줄평처럼 오래 걸리거나 비용이 드는 잡을 맛보기로 돌릴 때) */
    public JobExecution start(String jobName, Long limit) throws Exception {
        Job job = jobs.get(jobName);
        if (job == null) {
            throw new IllegalArgumentException("없는 잡: " + jobName + " (가능: " + jobs.keySet() + ")");
        }
        if (!jobRepository.findRunningJobExecutions(jobName).isEmpty()) {
            throw new IllegalStateException(jobName + "이(가) 이미 실행 중입니다.");
        }
        JobParametersBuilder builder = new JobParametersBuilder()
                .addLong("requestedAt", System.currentTimeMillis());  // 매번 새 JobInstance
        if (limit != null) {
            builder.addLong("limit", limit);
        }
        JobParameters params = builder.toJobParameters();
        return jobOperator.start(job, params);
    }

    /** 실패하거나 중단된 실행을 멈춘 지점부터 이어서 실행한다. */
    public JobExecution restart(long executionId) throws Exception {
        JobExecution execution = jobRepository.getJobExecution(executionId);
        if (execution == null) {
            throw new IllegalArgumentException("없는 실행: " + executionId);
        }
        return jobOperator.restart(execution);
    }

    /** 실행하고 끝날 때까지 기다린다 (파이프라인 · 작업 서버). 같은 잡이 이미 돌고 있으면 그게 끝난 뒤 새로 실행 */
    public JobExecution runAndWait(String jobName, Long limit) throws Exception {
        awaitIdle(jobName);
        return await(start(jobName, limit));
    }

    /** 같은 잡이 돌고 있으면 끝날 때까지 기다린다 */
    public void awaitIdle(String jobName) throws InterruptedException {
        while (!jobRepository.findRunningJobExecutions(jobName).isEmpty()) {
            Thread.sleep(pollMs);
        }
    }

    /** 실행이 끝날 때까지 기다린 뒤 최종 상태 */
    public JobExecution await(JobExecution started) throws InterruptedException {
        while (true) {
            JobExecution now = jobRepository.getJobExecution(started.getId());
            if (now != null && !now.getStatus().isRunning()) {
                return now;
            }
            Thread.sleep(pollMs);
        }
    }

    /**
     * 작업 서버가 뜰 때: 지난번에 돌다가 끊긴 실행(서버가 꺼져 STARTED로 남은 것)을 FAILED로 → 관리 API로 이어서 재시작할 수 있다.
     * 잡을 실행하는 서버가 하나뿐일 때만 안전하다 (작업 서버는 advisory lock으로 하나만 뜬다).
     */
    public int failInterrupted() {
        String reason = "서버가 꺼져 중단됨 (작업 서버가 다시 켜질 때 정리)";
        jdbc.sql("""
                update batch_step_execution set status = 'FAILED', exit_code = 'FAILED', exit_message = ?, end_time = now()
                where status in ('STARTING', 'STARTED', 'STOPPING')""").param(reason).update();
        return jdbc.sql("""
                update batch_job_execution set status = 'FAILED', exit_code = 'FAILED', exit_message = ?, end_time = now()
                where status in ('STARTING', 'STARTED', 'STOPPING')""").param(reason).update();
    }

    public JobExecution execution(long executionId) {
        return jobRepository.getJobExecution(executionId);
    }

    public List<JobExecution> recentExecutions(String jobName, int count) {
        return jobRepository.getJobInstances(jobName, 0, count).stream()
                .flatMap(instance -> jobRepository.getJobExecutions(instance).stream())
                .sorted((a, b) -> Long.compare(b.getId(), a.getId()))
                .limit(count)
                .toList();
    }
}
