package dev.seomyeongin.ott.batch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.normalize.TagRules;
import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.tagging.TitleTagger;

/**
 * LLM 태깅 잡: TMDB 키워드만으로는 비어 있는 태그(한국 작품, 분위기 · 시기 · 누구와 볼까)를 채운다.
 * <ul>
 *   <li>결과는 title_tag(source = 'LLM', weight = 확신도). TMDB 키워드로 이미 붙은 태그는 다시 넣지 않는다</li>
 *   <li>입력(작품 정보 + 태그 목록 + 모델)의 해시를 title_tag_run에 남겨 같은 입력이면 다시 묻지 않는다.
 *       줄거리 · 리뷰 요약이 바뀌거나 사전에 태그가 늘면 다시 붙인다</li>
 *   <li>OTT에서 볼 수 있는 작품만. 처음 붙이는 작품 → 한국 작품 → 태그가 적은 작품 → 인기순.
 *       모델에게 새로 묻는 수만 한 번에 ott.tag.max-per-run(또는 잡 파라미터 limit)편으로 막고, 입력이 그대로인 작품은
 *       모두 확인해 대상에서 뺀다 (상세를 7일마다 다시 받아 매일 5천 편쯤이 대상이 된다)</li>
 *   <li>끝나면 작품 정보와 어긋나는 태그를 지운다 ({@link TagRules})</li>
 * </ul>
 */
@Configuration
public class TitleTagJobConfig {

    public static final String JOB_NAME = "titleTagJob";
    private static final Logger log = LoggerFactory.getLogger(TitleTagJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final TitleTagger tagger;
    private final int maxPerRun;

    public TitleTagJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            TitleTagger tagger, @Value("${ott.tag.max-per-run:2000}") int maxPerRun) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.tagger = tagger;
        this.maxPerRun = maxPerRun;
    }

    /** 확인한 작품. tags가 null이면 입력이 지난번과 같아 묻지 않은 것 */
    record Checked(long titleId, String inputHash, Map<String, Double> tags) {
    }

    /** 잡 한 번 동안 쓰는 것: 사전 · system 프롬프트(한 번만 만든다)와 센 수 */
    private static final class Run {
        final TitleTagger.Dictionary dict;
        final String system;
        final long maxAsk;
        long asked;
        long same;
        long left;

        Run(TitleTagger tagger, long maxAsk) {
            this.dict = tagger.dictionary();
            this.system = tagger.system(dict);
            this.maxAsk = maxAsk;
        }
    }

    @Bean
    Job titleTagJob(Step titleTagStep, Step tagRuleStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(titleTagStep).next(tagRuleStep).build();
    }

    @Bean
    Step titleTagStep(ListItemReader<Long> titlesToTagReader) {
        AtomicReference<Run> run = new AtomicReference<>();   // 스텝 빈은 싱글턴이라 실행마다 새로 넣는다 (사전이 바뀌었을 수 있다)
        return new StepBuilder("titleTagStep", jobRepository)
                .<Long, Checked>chunk(10)
                .transactionManager(txManager)
                .reader(titlesToTagReader)
                .processor(id -> check(id, run.get()))
                .writer(chunk -> chunk.getItems().forEach(this::save))
                .listener(new StepExecutionListener() {
                    @Override
                    public void beforeStep(StepExecution step) {
                        Long limit = step.getJobExecution().getJobParameters().getLong("limit");
                        run.set(new Run(tagger, limit != null ? limit : maxPerRun));
                    }

                    @Override
                    public ExitStatus afterStep(StepExecution step) {
                        Run r = run.get();
                        log.info("태그: 새로 물어봄 {}편, 그대로 {}편, 다음 실행으로 미룸 {}편", r.asked, r.same, r.left);
                        return null;
                    }
                })
                .faultTolerant()
                .skip(LlmException.class)
                .skipLimit(30)
                .build();
    }

    @Bean
    Step tagRuleStep() {
        return SqlStep.of("tagRuleStep", TagRules.sql(), jobRepository, txManager, jdbc);
    }

    private Checked check(long titleId, Run run) {
        String prompt = tagger.prompt(titleId);
        String hash = sha256(tagger.model() + "\n" + run.system + "\n" + prompt);
        String previous = jdbc.query("select input_hash from title_tag_run where title_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, titleId);
        if (hash.equals(previous)) {
            run.same++;
            return new Checked(titleId, hash, null);
        }
        if (run.asked >= run.maxAsk) {
            run.left++;
            return null;   // 이번 몫을 다 썼다. tagged_at이 그대로라 다음 실행에서 다시 대상이 된다
        }
        run.asked++;
        return new Checked(titleId, hash, tagger.tag(run.dict, run.system, prompt));
    }

    private void save(Checked t) {
        if (t.tags() == null) {
            jdbc.update("update title_tag_run set tagged_at = now() where title_id = ?", t.titleId());
            return;
        }
        jdbc.update("delete from title_tag where title_id = ? and source = 'LLM'", t.titleId());
        t.tags().forEach((code, confidence) -> jdbc.update("""
                insert into title_tag (title_id, tag_id, source, weight)
                select ?, tag.id, 'LLM', ? from tag
                where tag.code = ? and tag.active
                  and not exists (select 1 from title_tag x where x.title_id = ? and x.tag_id = tag.id)
                """, t.titleId(), confidence.floatValue(), code, t.titleId()));
        jdbc.update("""
                insert into title_tag_run (title_id, model, input_hash, tag_count, tagged_at) values (?, ?, ?, ?, now())
                on conflict (title_id) do update set model = excluded.model, input_hash = excluded.input_hash,
                    tag_count = excluded.tag_count, tagged_at = now()
                """, t.titleId(), tagger.model(), t.inputHash(), t.tags().size());
    }

    /**
     * 처음이거나, 마지막으로 확인한(tagged_at) 뒤 상세 · 리뷰 요약을 다시 받은 작품. (사전이 바뀐 경우는 해시로 걸러지니
     * 대상에 넣지 않는다: 사전을 바꾼 뒤 전체를 다시 하려면 title_tag_run을 비운다)
     */
    @Bean
    @StepScope
    ListItemReader<Long> titlesToTagReader() {
        List<Long> ids = jdbc.queryForList("""
                select t.id
                from title t
                left join title_tag_run r on r.title_id = t.id
                left join title_review_summary s on s.title_id = t.id
                where t.detail_fetched_at is not null
                  and exists (select 1 from title_provider p where p.title_id = t.id)
                  and (r.title_id is null or r.tagged_at < t.updated_at
                       or r.tagged_at < coalesce(s.summary_generated_at, '-infinity'))
                order by r.title_id is null desc,
                         'KR' = any(t.origin_countries) desc nulls last,
                         (select count(*) from title_tag tt where tt.title_id = t.id) <= 2 desc,
                         t.tmdb_popularity desc nulls last, t.id
                """, Long.class);
        log.info("태그 확인 대상 {}편 (모델 {})", ids.size(), tagger.model());
        return new ListItemReader<>(ids);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
