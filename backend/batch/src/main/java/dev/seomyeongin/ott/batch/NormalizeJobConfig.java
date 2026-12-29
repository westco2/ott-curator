package dev.seomyeongin.ott.batch;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.batch.infrastructure.item.support.ListItemReader;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import dev.seomyeongin.ott.normalize.TagDictionary;
import dev.seomyeongin.ott.normalize.TagDictionary.TagDef;
import dev.seomyeongin.ott.normalize.TagRules;
import dev.seomyeongin.ott.normalize.TitleNormalizer;

/**
 * 정규화 잡 (설계 4장). 원본(raw)에서 표준화 결과를 다시 계산하므로 몇 번을 돌려도 결과가 같다.
 * <ol>
 *   <li>태그 사전 동기화: tags.tsv → tag · tag_synonym</li>
 *   <li>제목 정규화: 검색 · 매칭용 정규화 제목과 초성 (바뀐 작품만)</li>
 *   <li>공통 장르: TMDB 영화/TV 장르 → 공통 장르 19개</li>
 *   <li>태그: TMDB 키워드 → 사전 태그, 사전에 없는 키워드는 후보로. 작품 정보와 어긋나는 태그는 지운다({@link TagRules})</li>
 *   <li>품질점수: 투표 수 보정(Bayesian) → 소스 · 영화/드라마별 백분위 → 신뢰도 가중 평균 → 장르 내 백분위</li>
 * </ol>
 */
@Configuration
public class NormalizeJobConfig {

    public static final String JOB_NAME = "normalizeJob";
    /** 품질점수에서 "중간(0.5)" 가상 의견의 가중치. 투표가 충분한 소스 하나의 신뢰도가 약 1이다. */
    static final double PRIOR_WEIGHT = 1.0;
    private static final Logger log = LoggerFactory.getLogger(NormalizeJobConfig.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager txManager;
    private final JdbcTemplate jdbc;

    public NormalizeJobConfig(JobRepository jobRepository, PlatformTransactionManager txManager, JdbcTemplate jdbc) {
        this.jobRepository = jobRepository;
        this.txManager = txManager;
        this.jdbc = jdbc;
    }

    @Bean
    Job normalizeJob(Step tagDictionarySyncStep, Step titleNormalizeStep, Step genreNormalizeStep,
            Step tagNormalizeStep, Step qualityStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(tagDictionarySyncStep)
                .next(titleNormalizeStep)
                .next(genreNormalizeStep)
                .next(tagNormalizeStep)
                .next(qualityStep)
                .build();
    }

    // ---- 1. 태그 사전

    @Bean
    Step tagDictionarySyncStep(@Value("classpath:normalize/tags.tsv") Resource tagsFile) {
        return new StepBuilder("tagDictionarySyncStep", jobRepository).tasklet((contribution, ctx) -> {
            List<TagDef> tags = TagDictionary.load(tagsFile);
            jdbc.update("update tag set active = false");
            for (TagDef t : tags) {
                jdbc.update("""
                        insert into tag (code, name_ko, category, active) values (?, ?, ?, true)
                        on conflict (code) do update set name_ko = excluded.name_ko, category = excluded.category,
                            active = true
                        """, t.code(), t.nameKo(), t.category());
            }
            jdbc.update("delete from tag_synonym");
            for (TagDef t : tags) {
                jdbc.batchUpdate("insert into tag_synonym (term, tag_id) select ?, id from tag where code = ?",
                        List.copyOf(t.terms()), t.terms().size(), (ps, term) -> {
                            ps.setString(1, term);
                            ps.setString(2, t.code());
                        });
            }
            int synonyms = tags.stream().mapToInt(t -> t.terms().size()).sum();
            log.info("태그 사전: 태그 {}개, 동의어 {}개", tags.size(), synonyms);
            contribution.incrementWriteCount(tags.size());
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }

    // ---- 2. 제목 정규화 (청크)

    record TitleNames(long id, String titleKo, String originalTitle, String titleEn) {
    }

    record NormalizedNames(long id, String normTitle, String normOriginal, String normEn, String choseong) {
    }

    @Bean
    Step titleNormalizeStep(ListItemReader<TitleNames> titlesToNormalizeReader) {
        return new StepBuilder("titleNormalizeStep", jobRepository)
                .<TitleNames, NormalizedNames>chunk(1000)
                .transactionManager(txManager)
                .reader(titlesToNormalizeReader)
                .processor(t -> new NormalizedNames(t.id(),
                        TitleNormalizer.normalize(t.titleKo()),
                        TitleNormalizer.normalize(t.originalTitle()),
                        TitleNormalizer.normalize(t.titleEn()),
                        TitleNormalizer.choseong(t.titleKo())))
                .writer(normalizedNamesWriter())
                .build();
    }

    /** 처음이거나, 정규화 이후 상세가 다시 수집된 작품만 */
    @Bean
    @StepScope
    ListItemReader<TitleNames> titlesToNormalizeReader() {
        return new ListItemReader<>(jdbc.query("""
                select id, title_ko, original_title, title_en from title
                where normalized_at is null or normalized_at < updated_at
                """, (rs, i) -> new TitleNames(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4))));
    }

    private ItemWriter<NormalizedNames> normalizedNamesWriter() {
        return chunk -> jdbc.batchUpdate("""
                update title set norm_title = ?, norm_original = ?, norm_en = ?, choseong = ?, normalized_at = now() where id = ?
                """, chunk.getItems(), chunk.size(), (ps, n) -> {
                    ps.setString(1, n.normTitle());
                    ps.setString(2, n.normOriginal());
                    ps.setString(3, n.normEn());
                    ps.setString(4, n.choseong());
                    ps.setLong(5, n.id());
                });
    }

    // ---- 3. 공통 장르

    @Bean
    Step genreNormalizeStep() {
        return sqlStep("genreNormalizeStep", """
                delete from title_genre;
                insert into title_genre (title_id, genre_code)
                select distinct g.title_id, m.genre_code
                from title_genre_raw g join genre_mapping m on m.tmdb_genre_id = g.tmdb_genre_id;
                """);
    }

    // ---- 4. 태그

    /** DB 쪽 키워드 정규화: TagDictionary.normalizeTerm과 같은 규칙 (소문자, 앞뒤 공백 제거, 연속 공백 하나로) */
    private static final String NORM_KEYWORD = "regexp_replace(lower(trim(k.name)), '\\s+', ' ', 'g')";

    @Bean
    Step tagNormalizeStep() {
        return sqlStep("tagNormalizeStep", """
                delete from title_tag where source = 'TMDB_KEYWORD';
                insert into title_tag (title_id, tag_id, source, weight)
                select distinct k.title_id, s.tag_id, 'TMDB_KEYWORD', 1.0
                from title_keyword_raw k
                join tag_synonym s on s.term = %1$s
                join tag t on t.id = s.tag_id and t.active;

                delete from tag_candidate;
                insert into tag_candidate (term, title_count)
                select %1$s, count(distinct k.title_id)
                from title_keyword_raw k
                where not exists (select 1 from tag_synonym s where s.term = %1$s)
                group by 1
                having count(distinct k.title_id) >= 5;
                """.formatted(NORM_KEYWORD) + TagRules.sql());
    }

    // ---- 5. 품질점수

    /**
     * <ul>
     *   <li>m(신뢰 기준 투표 수) = 소스 · 영화/드라마별 투표 수 중앙값(최소 50), C = 그 그룹 전체 평균 점수.
     *       C를 "투표 많은 작품" 평균으로 잡으면(그쪽이 평점이 높다) 표가 적은 작품이 평균 이상으로 끌려 올라간다.</li>
     *   <li>bayes = (v·R + m·C) / (v + m), 0~1로 환산 (TMDB · IMDb는 10점 만점)</li>
     *   <li>소스 · 영화/드라마별 백분위를 신뢰도 v/(v+m)로 가중 평균하되, "중간(0.5)"이라는 가상의 의견을
     *       가중치 {@value #PRIOR_WEIGHT}로 함께 섞는다. 표가 적은 작품은 평균 근처에 몰려 있어 백분위가 과장되기 쉬운데
     *       (1표 10점 → 상위 23%), 이렇게 하면 근거가 부족한 작품은 중간에 머문다. 그 값을 다시 백분위로 = combined_pct</li>
     *   <li>genre_pct = 작품이 속한 각 장르 안에서의 combined 백분위 평균 (공포 · 코미디처럼 평점이 짠 장르 보정)</li>
     *   <li>review_wilson(리뷰 긍정 비율, Step 3)은 보존하고, 있으면 품질점수에 20% 반영</li>
     * </ul>
     */
    @Bean
    Step qualityStep() {
        return sqlStep("qualityStep", """
                with scored as (
                    select r.title_id, r.source, t.type, r.vote_count as v,
                           r.score / case r.source when 'WATCHA' then 5.0 else 10.0 end as r
                    from rating_raw r join title t on t.id = r.title_id
                    where r.vote_count > 0 and r.source in ('TMDB', 'IMDB')
                ),
                params as (
                    select source, type,
                           greatest(50, percentile_cont(0.5) within group (order by v)) as m,
                           avg(r) as c
                    from scored group by source, type
                ),
                bayes as (
                    select s.title_id, s.source, s.type, s.v, p.m,
                           (s.v * s.r + p.m * p.c) / (s.v + p.m) as bayes
                    from scored s join params p on p.source = s.source and p.type = s.type
                ),
                ranked as (
                    select *, percent_rank() over (partition by source, type order by bayes) as pct,
                           v::numeric / (v + m) as conf
                    from bayes
                ),
                per_title as (
                    select title_id,
                           max(bayes) filter (where source = 'TMDB') as tmdb_bayes,
                           max(pct)   filter (where source = 'TMDB') as tmdb_pct,
                           max(bayes) filter (where source = 'IMDB') as imdb_bayes,
                           max(pct)   filter (where source = 'IMDB') as imdb_pct,
                           (sum(pct * conf) + 0.5 * %1$s) / (sum(conf) + %1$s) as shrunk
                    from ranked group by title_id
                ),
                combined as (
                    select p.*, percent_rank() over (partition by t.type order by p.shrunk) as combined
                    from per_title p join title t on t.id = p.title_id
                ),
                genre_ranked as (
                    select tg.title_id,
                           percent_rank() over (partition by t.type, tg.genre_code order by p.combined) as gp
                    from title_genre tg
                    join title t on t.id = tg.title_id
                    join combined p on p.title_id = tg.title_id
                ),
                genre_avg as (
                    select title_id, avg(gp) as genre_pct from genre_ranked group by title_id
                ),
                popularity as (
                    select id as title_id,
                           percent_rank() over (partition by type order by tmdb_popularity nulls first) as popularity_pct
                    from title
                )
                insert into title_quality (title_id, tmdb_bayes, tmdb_pct, imdb_bayes, imdb_pct, combined_pct, genre_pct,
                                           popularity_pct, quality_score, computed_at)
                select pop.title_id, p.tmdb_bayes, p.tmdb_pct, p.imdb_bayes, p.imdb_pct, p.combined, g.genre_pct,
                       pop.popularity_pct, p.combined, now()
                from popularity pop
                left join combined p on p.title_id = pop.title_id
                left join genre_avg g on g.title_id = pop.title_id
                on conflict (title_id) do update set
                    tmdb_bayes = excluded.tmdb_bayes, tmdb_pct = excluded.tmdb_pct,
                    imdb_bayes = excluded.imdb_bayes, imdb_pct = excluded.imdb_pct,
                    combined_pct = excluded.combined_pct, genre_pct = excluded.genre_pct,
                    popularity_pct = excluded.popularity_pct,
                    quality_score = case when title_quality.review_wilson is null then excluded.combined_pct
                                         else 0.8 * excluded.combined_pct + 0.2 * title_quality.review_wilson end,
                    computed_at = now();
                """.formatted(PRIOR_WEIGHT));
    }

    private Step sqlStep(String name, String sql) {
        return SqlStep.of(name, sql, jobRepository, txManager, jdbc);
    }
}
