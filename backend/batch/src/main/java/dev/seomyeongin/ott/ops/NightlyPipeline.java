package dev.seomyeongin.ott.ops;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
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

/**
 * 새벽 파이프라인: 잡을 정해진 순서대로, 앞 잡이 끝나야 다음 잡을 시작한다 (시각만 정해 두면 앞 잡이 늦을 때 겹치거나 옛 데이터로 돈다).
 * <ul>
 *   <li>하루 한 번, ott.schedule.pipeline-at 이후. 그 시각에 서버가 꺼져 있었으면 켜질 때 따라잡는다</li>
 *   <li>중간에 서버가 꺼지면 다음에 켜질 때 끝낸 잡은 건너뛰고 이어서 한다 (pipeline_run.done)</li>
 *   <li>잡 하나가 실패해도 나머지는 돈다 (수집이 실패해도 어제까지 데이터로 분석 · 한줄평은 할 수 있다). 끝나면 결과를 알린다</li>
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

    public NightlyPipeline(JobRunService jobs, JdbcClient jdbc, HomeChangePublisher home, Notifier notifier, OttProperties props) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.home = home;
        this.notifier = notifier;
        this.props = props;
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

    /** 그날 파이프라인 (끝낸 잡은 건너뛴다). 끝까지 기다린다 */
    public void run(LocalDate day) {
        Instant began = Instant.now();
        jdbc.sql("insert into pipeline_run (day) values (?) on conflict (day) do nothing").param(day).update();
        List<String> done = jdbc.sql("select unnest(done) from pipeline_run where day = ?").param(day).query(String.class).list();
        List<String> report = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        log.info("새벽 파이프라인 {} 시작 (끝낸 잡 {}개 건너뜀)", day, done.size());
        for (String job : jobsFor(day)) {
            if (done.contains(job)) {
                continue;
            }
            Instant t = Instant.now();
            String result;
            try {
                JobExecution e = jobs.runAndWait(job, null);
                result = e.getStatus() == BatchStatus.COMPLETED ? null : e.getStatus().name() + " " + e.getExitStatus().getExitDescription();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                result = ex.getClass().getSimpleName() + " " + ex.getMessage();
            }
            if (result == null) {
                jdbc.sql("update pipeline_run set done = array_append(done, :j), failed = array_remove(failed, :j) where day = :d")
                        .param("j", job).param("d", day).update();
                report.add(job + " " + minutes(t));
            } else {
                jdbc.sql("update pipeline_run set failed = array_append(array_remove(failed, :j), :j) where day = :d")
                        .param("j", job).param("d", day).update();
                String brief = result.length() > 200 ? result.substring(0, 200) + "…" : result;
                failed.add(job + ": " + brief.strip());
                log.error("새벽 파이프라인 {} 실패: {}", job, result);
            }
            home.publish();
        }
        jdbc.sql("update pipeline_run set finished_at = now() where day = ?").param(day).update();
        String took = minutes(began);
        if (failed.isEmpty()) {
            notifier.send("새벽 작업 완료 (" + took + ")", String.join("\n", report));
        } else {
            notifier.send("새벽 작업 일부 실패 (" + took + ")", String.join("\n", failed)
                    + (report.isEmpty() ? "" : "\n완료: " + String.join(", ", report)));
        }
    }

    private static String minutes(Instant from) {
        long m = Duration.between(from, Instant.now()).toMinutes();
        return m >= 60 ? (m / 60) + "시간 " + (m % 60) + "분" : m + "분";
    }
}
