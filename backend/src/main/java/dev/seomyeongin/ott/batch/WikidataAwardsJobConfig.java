package dev.seomyeongin.ott.batch;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.source.wikidata.WikidataAwardsClient;
import dev.seomyeongin.ott.source.wikidata.WikidataAwardsClient.Award;

/**
 * 위키데이터 수상 · 후보 기록. IMDb ID가 있는 작품을 300개씩 묶어 물어보고, 묶음마다 커밋한다
 * (중간에 멈춰도 이미 받은 묶음은 남는다). 공용 서비스라 묶음 사이에 1초 쉰다.
 */
@Configuration
public class WikidataAwardsJobConfig {

    public static final String JOB_NAME = "wikidataAwardsJob";
    static final int BATCH = 300;
    private static final Logger log = LoggerFactory.getLogger(WikidataAwardsJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;

    public WikidataAwardsJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
    }

    @Bean
    Job wikidataAwardsJob(Step wikidataAwardsStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(wikidataAwardsStep).build();
    }

    @Bean
    Step wikidataAwardsStep(AwardsTasklet awardsTasklet) {
        return new StepBuilder("wikidataAwardsStep", jobRepository).tasklet(awardsTasklet, txManager).build();
    }

    @Bean
    @StepScope
    AwardsTasklet awardsTasklet(JdbcTemplate jdbc, WikidataAwardsClient wikidata,
            @Value("#{jobParameters['limit']}") Long limit,
            @Value("${ott.wikidata.pause:PT1S}") Duration pause) {
        return new AwardsTasklet(jdbc, wikidata, limit, pause);
    }

    /** 한 번 불릴 때마다 한 묶음을 처리하고 CONTINUABLE을 돌려준다 → 묶음마다 트랜잭션이 끝난다 */
    static class AwardsTasklet implements Tasklet {

        private final JdbcTemplate jdbc;
        private final WikidataAwardsClient wikidata;
        private final Duration pause;
        private final List<Object[]> titles;   // [title_id, imdb_id]
        private int offset;
        private int saved;

        AwardsTasklet(JdbcTemplate jdbc, WikidataAwardsClient wikidata, Long limit, Duration pause) {
            this.jdbc = jdbc;
            this.wikidata = wikidata;
            this.pause = pause;
            this.titles = jdbc.query("""
                    select id, imdb_id from title where imdb_id is not null
                    order by tmdb_popularity desc nulls last, id limit ?""",
                    (rs, i) -> new Object[] { rs.getLong(1), rs.getString(2) }, limit == null ? Integer.MAX_VALUE : limit);
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            if (offset >= titles.size()) {
                log.info("위키데이터 수상 기록: 작품 {}편 확인, {}건 저장", titles.size(), saved);
                return RepeatStatus.FINISHED;
            }
            List<Object[]> batch = titles.subList(offset, Math.min(offset + BATCH, titles.size()));
            offset += batch.size();
            java.util.Map<String, Long> idByImdb = new java.util.HashMap<>();
            batch.forEach(t -> idByImdb.put((String) t[1], (Long) t[0]));

            List<Award> awards = wikidata.fetch(List.copyOf(idByImdb.keySet()));
            jdbc.batchUpdate("delete from title_award where title_id = ?", batch, batch.size(),
                    (ps, t) -> ps.setLong(1, (Long) t[0]));
            jdbc.batchUpdate("""
                    insert into title_award (title_id, award_qid, result, year, name_en, name_ko, ceremony)
                    values (?, ?, ?, ?, ?, ?, ?) on conflict do nothing""", awards, 500, (ps, a) -> {
                ps.setLong(1, idByImdb.get(a.imdbId()));
                ps.setString(2, a.awardQid());
                ps.setString(3, a.result());
                ps.setInt(4, a.year());
                ps.setString(5, a.nameEn());
                ps.setString(6, a.nameKo());
                ps.setString(7, a.ceremony());
            });
            saved += awards.size();
            contribution.incrementReadCount();
            contribution.incrementWriteCount(awards.size());
            if (offset / BATCH % 10 == 0) {
                log.info("위키데이터 수상 기록 진행: {}/{}편, {}건", offset, titles.size(), saved);
            }
            Thread.sleep(pause);
            return RepeatStatus.CONTINUABLE;
        }
    }
}
