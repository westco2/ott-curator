package dev.seomyeongin.ott.batch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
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
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.embed.Embedder;
import dev.seomyeongin.ott.embed.TitleEmbeddingTexts;
import dev.seomyeongin.ott.embed.Vectors;

/**
 * 작품 임베딩 잡 (Step 4.5 · 5). 의미 검색과 취향 추천에 쓴다.
 * 입력 글(+모델)의 해시가 지난번과 같으면 건너뛴다 → 한줄평이 새로 생긴 작품만 다시 계산. 인기작부터, 32편씩 묶어서.
 */
@Configuration
public class TitleEmbedJobConfig {

    public static final String JOB_NAME = "titleEmbedJob";
    static final int CHUNK = 32;
    private static final Logger log = LoggerFactory.getLogger(TitleEmbedJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;
    private final Embedder embedder;
    private final TitleEmbeddingTexts texts;

    public TitleEmbedJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc,
            Embedder embedder, TitleEmbeddingTexts texts) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
        this.embedder = embedder;
        this.texts = texts;
    }

    @Bean
    Job titleEmbedJob(Step titleEmbedStep) {
        return new JobBuilder(JOB_NAME, jobRepository).start(titleEmbedStep).build();
    }

    @Bean
    Step titleEmbedStep(ListItemReader<Long> titlesToEmbedReader) {
        return new StepBuilder("titleEmbedStep", jobRepository)
                .<Long, Long>chunk(CHUNK)
                .transactionManager(txManager)
                .reader(titlesToEmbedReader)
                .writer(this::write)
                .build();
    }

    @Bean
    @StepScope
    ListItemReader<Long> titlesToEmbedReader(@Value("#{jobParameters['limit']}") Long limit) {
        List<Long> ids = jdbc.queryForList("""
                select t.id from title t where t.detail_fetched_at is not null
                order by t.tmdb_popularity desc nulls last, t.id limit ?
                """, Long.class, limit != null ? limit : Integer.MAX_VALUE);
        log.info("임베딩 확인 대상 {}편 (모델 {})", ids.size(), embedder.model());
        return new ListItemReader<>(ids);
    }

    void write(Chunk<? extends Long> chunk) {
        List<Long> ids = new ArrayList<>(chunk.getItems());
        Map<Long, String> docs = texts.load(ids);
        Map<Long, String> previous = new java.util.HashMap<>();
        jdbc.query("select title_id, input_hash from title_embedding where title_id = any(?)",
                rs -> { previous.put(rs.getLong(1), rs.getString(2)); }, (Object) ids.toArray(Long[]::new));

        List<Long> todo = new ArrayList<>();
        List<String> todoTexts = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        for (Long id : ids) {
            String text = docs.get(id);
            if (text == null) continue;
            String hash = sha256(embedder.model() + "\n" + text);
            if (hash.equals(previous.get(id))) continue;
            todo.add(id);
            todoTexts.add(text);
            hashes.add(hash);
        }
        if (todo.isEmpty()) {
            return;
        }
        List<float[]> vectors = embedder.embed(todoTexts);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < todo.size(); i++) {
            rows.add(new Object[] { todo.get(i), embedder.model(), hashes.get(i), Vectors.literal(vectors.get(i)) });
        }
        jdbc.batchUpdate("""
                insert into title_embedding (title_id, model, input_hash, embedding) values (?, ?, ?, ?::vector)
                on conflict (title_id) do update set model = excluded.model, input_hash = excluded.input_hash,
                    embedding = excluded.embedding, updated_at = now()
                """, rows);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
