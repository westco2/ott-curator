package dev.seomyeongin.ott.batch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.review.LlmException;
import dev.seomyeongin.ott.tagging.TitleTagger;

/**
 * LLM 태깅 잡: TMDB 키워드만으로는 비어 있는 태그(한국 작품, 분위기 · 시기 · 누구와 볼까)를 채운다.
 * <ul>
 *   <li>결과는 title_tag(source = 'LLM', weight = 확신도). TMDB 키워드로 이미 붙은 태그는 다시 넣지 않는다</li>
 *   <li>입력(작품 정보 + 태그 목록 + 모델)의 해시를 title_tag_run에 남겨 같은 입력이면 건너뛴다.
 *       줄거리 · 리뷰 요약이 바뀌거나 사전에 태그가 늘면 다시 붙인다</li>
 *   <li>OTT에서 볼 수 있는 작품만. 처음 붙이는 작품 → 한국 작품 → 태그가 적은 작품 → 인기순.
 *       한 번에 ott.tag.max-per-run(또는 잡 파라미터 limit)편</li>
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

    record Tagged(long titleId, String inputHash, Map<String, Double> tags) {
    }

    @Bean
    Job titleTagJob(Step titleTagStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(titleTagStep).build();
    }

    @Bean
    Step titleTagStep(ListItemReader<Long> titlesToTagReader) {
        // 사전 · system 프롬프트는 잡 한 번에 한 번만 만든다 (스텝 빈은 싱글턴이라 실행할 때 지연 생성)
        var context = new Object() {
            TitleTagger.Dictionary dict;
            String system;
        };
        return new StepBuilder("titleTagStep", jobRepository)
                .<Long, Tagged>chunk(10)
                .transactionManager(txManager)
                .reader(titlesToTagReader)
                .processor(id -> {
                    if (context.dict == null) {
                        context.dict = tagger.dictionary();
                        context.system = tagger.system(context.dict);
                    }
                    return tag(id, context.dict, context.system);
                })
                .writer(chunk -> chunk.getItems().forEach(this::save))
                .listener(new org.springframework.batch.core.listener.StepExecutionListener() {
                    @Override
                    public void beforeStep(org.springframework.batch.core.step.StepExecution stepExecution) {
                        context.dict = null;   // 사전이 바뀌었을 수 있으니 실행마다 새로
                    }
                })
                .faultTolerant()
                .skip(LlmException.class)
                .skipLimit(30)
                .build();
    }

    /** 입력이 지난번과 같으면 null (건너뜀) */
    private Tagged tag(long titleId, TitleTagger.Dictionary dict, String system) {
        String prompt = tagger.prompt(titleId);
        String hash = sha256(tagger.model() + "\n" + system + "\n" + prompt);
        String previous = jdbc.query("select input_hash from title_tag_run where title_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, titleId);
        if (hash.equals(previous)) {
            return null;
        }
        return new Tagged(titleId, hash, tagger.tag(dict, system, prompt));
    }

    private void save(Tagged t) {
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
     * 처음이거나, 태그를 붙인 뒤 상세 · 리뷰 요약이 바뀐 작품. (사전이 바뀐 경우는 해시로 걸러지니
     * 대상에 넣지 않는다: 사전을 바꾼 뒤 전체를 다시 하려면 title_tag_run을 비운다)
     */
    @Bean
    @StepScope
    ListItemReader<Long> titlesToTagReader(@Value("#{jobParameters['limit']}") Long limit) {
        long max = limit != null ? limit : maxPerRun;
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
                limit ?
                """, Long.class, max);
        log.info("태그 대상 {}편 (모델 {})", ids.size(), tagger.model());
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
