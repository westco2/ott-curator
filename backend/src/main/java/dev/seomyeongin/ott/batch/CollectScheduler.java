package dev.seomyeongin.ott.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 매일 자동 수집. 기본은 꺼져 있다 (OTT_SCHEDULE_ENABLED=true로 켬). */
@Component
@ConditionalOnProperty(prefix = "ott.schedule", name = "enabled", havingValue = "true")
public class CollectScheduler {

    private static final Logger log = LoggerFactory.getLogger(CollectScheduler.class);

    private final JobRunService jobs;

    public CollectScheduler(JobRunService jobs) {
        this.jobs = jobs;
    }

    @Scheduled(cron = "${ott.schedule.tmdb-cron}")
    void tmdb() {
        run(TmdbCollectJobConfig.JOB_NAME);
    }

    @Scheduled(cron = "${ott.schedule.imdb-cron}")
    void imdb() {
        if (jobs.jobNames().contains(ImdbRatingsJobConfig.JOB_NAME)) {
            run(ImdbRatingsJobConfig.JOB_NAME);
        }
    }

    @Scheduled(cron = "${ott.schedule.normalize-cron}")
    void normalize() {
        run(NormalizeJobConfig.JOB_NAME);
    }

    private void run(String jobName) {
        try {
            jobs.start(jobName);
        } catch (Exception e) {
            log.error("예약 실행 실패: {}", jobName, e);
        }
    }
}
