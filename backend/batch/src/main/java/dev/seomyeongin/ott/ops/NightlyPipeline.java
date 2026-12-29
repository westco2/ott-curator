package dev.seomyeongin.ott.ops;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.batch.ImdbRatingsJobConfig;
import dev.seomyeongin.ott.batch.JobRunService;
import dev.seomyeongin.ott.batch.NetflixTop10JobConfig;
import dev.seomyeongin.ott.batch.NormalizeJobConfig;
import dev.seomyeongin.ott.batch.ReviewAnalyzeJobConfig;
import dev.seomyeongin.ott.batch.TitleEmbedJobConfig;
import dev.seomyeongin.ott.batch.TitleSummaryJobConfig;
import dev.seomyeongin.ott.batch.TitleTagJobConfig;
import dev.seomyeongin.ott.batch.TmdbCollectJobConfig;
import dev.seomyeongin.ott.batch.WikidataAwardsJobConfig;
import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.review.ReviewAnalyzer;

/**
 * 새벽 파이프라인: 잡을 정해진 순서대로, 앞 잡이 끝나야 다음 잡을 시작한다 (시각만 정해 두면 앞 잡이 늦을 때 겹치거나 옛 데이터로 돈다).
 * <ul>
 *   <li>하루 한 번, ott.schedule.pipeline-at 이후. 그 시각에 서버가 꺼져 있었으면 켜질 때 따라잡는다</li>
 *   <li>중간에 서버가 꺼지면 다음에 켜질 때 끝낸 잡은 건너뛰고 이어서 한다 (pipeline_run.done)</li>
 *   <li>맨 앞에서 DB를 백업한다: 잡들이 데이터를 바꾸기 전 상태가 남는다 (DbBackup)</li>
 *   <li>잡 하나가 실패해도 나머지는 돈다 (수집이 실패해도 어제까지 데이터로 분석 · 한줄평은 할 수 있다). 끝나면 결과를 알린다</li>
 *   <li>실패는 아니지만 그냥 두면 안 되는 것(건너뛴 항목 · 밀린 재판정)은 알림에 "확인할 것"으로 적는다</li>
 *   <li>같은 잡이 이미 돌고 있으면(예: 관리 API로 시작한 긴 재분석) 끝나길 기다렸다가 새로 실행한다</li>
 * </ul>
 */
@Component
public class NightlyPipeline {

    /** 수집 → IMDb 평점 → 정리 → 넷플릭스 TOP 10 연결 → 리뷰 분석 → 한줄평 → LLM 태깅(한줄평을 근거로 쓴다) → 임베딩(태그를 쓴다) */
    static final List<String> ORDER = List.of(
            TmdbCollectJobConfig.JOB_NAME,
            ImdbRatingsJobConfig.JOB_NAME,
            NormalizeJobConfig.JOB_NAME,
            NetflixTop10JobConfig.JOB_NAME,
            ReviewAnalyzeJobConfig.JOB_NAME,
            TitleSummaryJobConfig.JOB_NAME,
            TitleTagJobConfig.JOB_NAME,
            TitleEmbedJobConfig.JOB_NAME);

    private static final Logger log = LoggerFactory.getLogger(NightlyPipeline.class);

    private final JobRunService jobs;
    private final JdbcClient jdbc;
    private final HomeChangePublisher home;
    private final Notifier notifier;
    private final OttProperties props;
    private final DbBackup backup;
    private final ReviewAnalyzer analyzer;

    public NightlyPipeline(JobRunService jobs, JdbcClient jdbc, HomeChangePublisher home, Notifier notifier, OttProperties props,
            DbBackup backup, ReviewAnalyzer analyzer) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.home = home;
        this.notifier = notifier;
        this.props = props;
        this.backup = backup;
        this.analyzer = analyzer;
    }

    /** 그날 돌릴 잡 (수상 기록은 자주 안 바뀌니 일요일만, 맨 앞). 꺼진 잡(상업 모드의 IMDb 등)은 뺀다 */
    public List<String> jobsFor(LocalDate day) {
        List<String> list = new ArrayList<>();
        if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            list.add(WikidataAwardsJobConfig.JOB_NAME);
        }
        list.addAll(ORDER);
        list.retainAll(jobs.jobNames());
        return list;
    }

    /** 지금 돌릴 차례인가: 시작 시각이 지났고 오늘 파이프라인을 아직 끝내지 않았다 */
    public boolean due(LocalDateTime now) {
        if (now.toLocalTime().isBefore(props.schedule().pipelineAt())) {
            return false;
        }
        return jdbc.sql("select count(*) from pipeline_run where day = ? and finished_at is not null")
                .param(now.toLocalDate()).query(Integer.class).single() == 0;
    }

    /** 관리 API: 오늘 파이프라인을 처음부터 다시 */
    public void rerun(LocalDate day) {
        jdbc.sql("delete from pipeline_run where day = ?").param(day).update();
        run(day);
    }

    /** 그날 파이프라인 (끝낸 일은 건너뛴다). 끝까지 기다린다 */
    public void run(LocalDate day) {
        Instant began = Instant.now();
        jdbc.sql("insert into pipeline_run (day) values (?) on conflict (day) do nothing").param(day).update();
        List<String> done = jdbc.sql("select unnest(done) from pipeline_run where day = ?").param(day).query(String.class).list();
        Result result = new Result();
        log.info("새벽 파이프라인 {} 시작 (끝낸 일 {}개 건너뜀)", day, done.size());
        try {
            if (backup.enabled() && !done.contains(DbBackup.NAME)) {
                step(day, DbBackup.NAME, backup::run, result);
            }
            for (String job : jobsFor(day)) {
                if (!done.contains(job)) {
                    step(day, job, () -> runJob(job, result), result);
                    home.publish();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        overdueRejudging().ifPresent(result.warnings::add);
        jdbc.sql("update pipeline_run set finished_at = now() where day = ?").param(day).update();
        notifier.send(result.title() + " (" + minutes(began) + ")", result.body());
    }

    /** 알림에 적을 것: 끝낸 일 · 실패한 일 · 실패는 아니지만 확인할 것 */
    static class Result {
        final List<String> report = new ArrayList<>();
        final List<String> failed = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        String title() {
            return (failed.isEmpty() ? "새벽 작업 완료" : "새벽 작업 일부 실패")
                    + (warnings.isEmpty() ? "" : " · 확인할 것 " + warnings.size());
        }

        String body() {
            List<String> lines = new ArrayList<>(failed);
            warnings.forEach(w -> lines.add("확인: " + w));
            if (lines.isEmpty()) {
                return String.join("\n", report);
            }
            if (!report.isEmpty()) {
                lines.add("완료: " + String.join(", ", report));
            }
            return String.join("\n", lines);
        }
    }

    /** 한 단계의 일. 알림에 덧붙일 말(없으면 빈 글)을 돌려주고, 실패하면 예외를 던진다 */
    private interface Work {
        String run() throws Exception;
    }

    private void step(LocalDate day, String name, Work work, Result result) throws InterruptedException {
        Instant t = Instant.now();
        try {
            String note = work.run();
            jdbc.sql("update pipeline_run set done = array_append(done, :j), failed = array_remove(failed, :j) where day = :d")
                    .param("j", name).param("d", day).update();
            result.report.add(name + " " + minutes(t) + (note.isEmpty() ? "" : " (" + note + ")"));
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            jdbc.sql("update pipeline_run set failed = array_append(array_remove(failed, :j), :j) where day = :d")
                    .param("j", name).param("d", day).update();
            String why = e instanceof JobFailed ? e.getMessage() : e.getClass().getSimpleName() + " " + e.getMessage();
            result.failed.add(name + ": " + (why.length() > 200 ? why.substring(0, 200) + "…" : why).strip());
            log.error("새벽 파이프라인 {} 실패: {}", name, why);
        }
    }

    private static class JobFailed extends Exception {
        JobFailed(JobExecution e) {
            super(e.getStatus().name() + " " + e.getExitStatus().getExitDescription());
        }
    }

    private String runJob(String job, Result result) throws Exception {
        JobExecution e = jobs.runAndWait(job, null);
        if (e.getStatus() != BatchStatus.COMPLETED) {
            throw new JobFailed(e);
        }
        // 항목을 건너뛰어도 잡은 COMPLETED다 → Ollama가 꺼져 리뷰를 하나도 못 읽어도 "완료"로 보인다
        long skipped = e.getStepExecutions().stream().mapToLong(StepExecution::getSkipCount).sum();
        if (skipped > 0) {
            result.warnings.add(job + "이(가) " + skipped + "건을 처리하지 못하고 건너뜀 (다음 실행에서 다시)");
        }
        return "";
    }

    /** 리뷰 분석이 끝났는데도 재판정을 기다리는 리뷰. 모델이 지워져 2주 넘게 멈춘 동안 "완료"로만 알린 적이 있다 (2026-12) */
    private Optional<String> overdueRejudging() {
        int pending = jdbc.sql("select count(*) from review_analysis where escalation = 'PENDING'").query(Integer.class).single();
        if (pending == 0 || !analyzer.escalationOn()) {
            return Optional.empty();
        }
        return Optional.of("리뷰 재판정 " + pending + "개가 밀려 있음 · " + analyzer.escalationProblem().orElse("모델 호출 실패 (batch.log)"));
    }

    private static String minutes(Instant from) {
        long m = Duration.between(from, Instant.now()).toMinutes();
        return m >= 60 ? (m / 60) + "시간 " + (m % 60) + "분" : m + "분";
    }
}
