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

    /** 새로 들어온 리뷰만 분석 (처음 한 번은 수 시간 걸리므로 관리 API로 직접 돌리는 편이 낫다) */
    @Scheduled(cron = "${ott.schedule.review-cron}")
    void reviews() {
        run(ReviewAnalyzeJobConfig.JOB_NAME);
    }

    @Scheduled(cron = "${ott.schedule.summary-cron}")
    void summaries() {
        run(TitleSummaryJobConfig.JOB_NAME);
    }

    /** 새 작품 · 바뀐 줄거리 · 새 한줄평만 다시 임베딩 (뜻으로 찾기 · 취향 추천) */
    @Scheduled(cron = "${ott.schedule.embed-cron:0 0 9 * * *}")
    void embeddings() {
        run(TitleEmbedJobConfig.JOB_NAME);
    }

    /** 넷플릭스는 매주 화요일(미국 시간)에 지난주 TOP 10을 올린다 */
    @Scheduled(cron = "${ott.schedule.netflix-cron:0 0 7 * * WED}")
    void netflixTop10() {
        run(NetflixTop10JobConfig.JOB_NAME);
    }

    /** 수상 기록은 자주 바뀌지 않으니 주 1회 */
    @Scheduled(cron = "${ott.schedule.awards-cron:0 0 3 * * SUN}")
    void awards() {
        run(WikidataAwardsJobConfig.JOB_NAME);
    }

    private void run(String jobName) {
        try {
            jobs.start(jobName);
        } catch (Exception e) {
            log.error("예약 실행 실패: {}", jobName, e);
        }
    }
}
