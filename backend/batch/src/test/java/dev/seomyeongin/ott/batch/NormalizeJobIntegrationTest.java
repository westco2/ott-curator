package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.normalize.TagRules;

/** 실제 Postgres에서 정규화 잡 전체를 돌려 장르 · 태그 · 품질점수 결과를 확인한다. */
@SpringBootTest(properties = { "ott.admin.password=test" })
@Import(TestcontainersConfiguration.class)
class NormalizeJobIntegrationTest {

    @Autowired
    JobRunService jobs;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    JdbcTemplate jdbc;

    long classic;      // 투표 많고 평점 높음
    long oneVote;      // 1표 10점
    long average;      // 투표 많고 평점 보통
    long drama;        // TV, 장르 묶음 · 키워드 확인용

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, person, tag, tag_candidate cascade");
        classic = title("MOVIE", 1, "기생충", "기생충", 90.0);
        oneVote = title("MOVIE", 2, "아무도 모르는 영화 (감독판)", "Nobody Knows", 0.5);
        average = title("MOVIE", 3, "보통 영화", "Average Movie", 30.0);
        for (int i = 0; i < 20; i++) {   // 백분위가 의미 있도록 평범한 작품을 채운다
            long id = title("MOVIE", 100 + i, "채움 " + i, "Filler " + i, 5.0);
            rating(id, "TMDB", 5.5 + i * 0.1, 200);
        }
        drama = title("TV", 10, "오징어 게임", "오징어 게임", 80.0);
        jdbc.update("update title set title_en = 'Squid Game' where id = ?", drama);

        rating(classic, "TMDB", 8.5, 20000);
        rating(classic, "IMDB", 8.5, 1_000_000);
        rating(oneVote, "TMDB", 10.0, 1);
        rating(average, "TMDB", 6.5, 3000);
        rating(average, "IMDB", 6.4, 50_000);
        rating(drama, "TMDB", 7.8, 15000);

        jdbc.update("insert into title_genre_raw (title_id, tmdb_genre_id, name) values (?, 10759, 'Action & Adventure'), (?, 18, 'Drama')", drama, drama);
        jdbc.update("insert into title_genre_raw (title_id, tmdb_genre_id, name) values (?, 10770, 'TV Movie')", average);
        jdbc.update("insert into title_keyword_raw (title_id, tmdb_keyword_id, name) values (?, 1, ' Death  Game '), (?, 2, 'Plot Twist')", drama, drama);
        for (long id : List.of(classic, oneVote, average, drama, title("TV", 11, "후보 작품", "Candidate", 1.0))) {
            jdbc.update("insert into title_keyword_raw (title_id, tmdb_keyword_id, name) values (?, 999, 'semi-basement')", id);
        }
    }

    @Test
    void 제목_장르_태그_품질점수를_계산한다() throws Exception {
        JobExecution e = runAndWait();
        assertThat(e.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        // 제목: 괄호 부제 제거, 초성
        Map<String, Object> names = jdbc.queryForMap("select norm_title, norm_original, choseong from title where id = ?", oneVote);
        assertThat(names).containsEntry("norm_title", "아무도모르는영화").containsEntry("norm_original", "nobodyknows");
        assertThat(jdbc.queryForMap("select choseong, norm_en from title where id = ?", drama))
                .containsEntry("choseong", "ㅇㅈㅇㄱㅇ").containsEntry("norm_en", "squidgame");

        // 장르: TV 묶음 장르는 둘로 나누고, 'TV 영화'는 장르로 쓰지 않는다
        assertThat(jdbc.queryForList("select genre_code from title_genre where title_id = ? order by 1", String.class, drama))
                .containsExactly("ACTION", "ADVENTURE", "DRAMA");
        assertThat(jdbc.queryForList("select genre_code from title_genre where title_id = ?", String.class, average)).isEmpty();

        // 태그: 대소문자 · 공백이 달라도 동의어로 연결, 사전에 없는 키워드(5편 이상)는 후보로
        assertThat(jdbc.queryForList("""
                select t.code from title_tag tt join tag t on t.id = tt.tag_id where tt.title_id = ? order by 1
                """, String.class, drama)).contains("survival", "twist");
        assertThat(jdbc.queryForObject("select title_count from tag_candidate where term = 'semi-basement'", Integer.class))
                .isEqualTo(5);

        // 품질: 1표 10점짜리가 투표 많은 고평점 작품을 넘지 못하고, 중간 근처에 머문다
        double classicPct = pct(classic);
        double oneVotePct = pct(oneVote);
        assertThat(classicPct).isGreaterThan(0.95);
        assertThat(oneVotePct).isLessThan(classicPct).isBetween(0.3, 0.8);
        assertThat(pct(average)).isLessThan(classicPct);
        // 평점이 없는 작품도 인기도 백분위는 갖는다
        assertThat(jdbc.queryForObject("select popularity_pct from title_quality where title_id = ?", Double.class, oneVote))
                .isNotNull();
    }

    @Test
    void 다시_돌려도_결과가_같고_바뀐_작품만_제목을_다시_정규화한다() throws Exception {
        runAndWait();
        List<Map<String, Object>> first = snapshot();

        JobExecution again = runAndWait();
        assertThat(again.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(snapshot()).isEqualTo(first);
        assertThat(step(again, "titleNormalizeStep")).isZero();

        jdbc.update("update title set title_ko = '오징어 게임 2', updated_at = now() where id = ?", drama);
        JobExecution afterChange = runAndWait();
        assertThat(step(afterChange, "titleNormalizeStep")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select norm_title from title where id = ?", String.class, drama)).isEqualTo("오징어게임2");
    }

    @Test
    void 작품_정보와_어긋나는_태그는_지우고_모르는_것은_둔다() throws Exception {
        runAndWait();   // 태그 사전을 먼저 채운다
        long titanic = tagged("MOVIE", 21, List.of(10749, 18), "romcom", "miniseries", "mood_romantic");
        long romcom = tagged("MOVIE", 22, List.of(10749, 35), "romcom");
        long loveStory = tagged("TV", 23, List.of(18), "romcom", "mood_light", "mood_romantic", "miniseries");
        long longSeries = tagged("TV", 24, List.of(18), "romcom", "mood_dramatic", "miniseries");
        long romanceGenre = tagged("TV", 28, List.of(10749, 35), "romcom");   // 드물게 로맨스 장르가 붙은 드라마
        long variety = tagged("TV", 25, List.of(), "variety", "miniseries");
        long volleyball = tagged("TV", 26, List.of(16), "mood_exciting");
        long palace = tagged("TV", 27, List.of(18), "joseon", "miniseries");
        jdbc.update("update title set season_count = 1, episode_count = 16, origin_countries = '{KR}' where id = ?", loveStory);
        jdbc.update("update title set season_count = 6, episode_count = 60 where id = ?", longSeries);
        jdbc.update("update title set season_count = 1, episode_count = 8 where id = ?", variety);
        jdbc.update("update title set origin_countries = '{JP}' where id = ?", volleyball);
        jdbc.update("update title set origin_countries = '{CN}', original_language = 'zh' where id = ?", palace);   // 회차는 모른다
        jdbc.update("insert into title_keyword_raw (title_id, tmdb_keyword_id, name) values (?, 3, 'competition'), (?, 4, 'anime')",
                volleyball, volleyball);

        assertThat(runAndWait().getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(tags(titanic)).containsExactly("mood_romantic");
        assertThat(tags(romcom)).containsExactly("romcom");
        assertThat(tags(loveStory)).containsExactly("miniseries", "mood_light", "mood_romantic", "romcom");
        assertThat(tags(longSeries)).containsExactly("mood_dramatic");
        assertThat(tags(romanceGenre)).containsExactly("romcom");
        assertThat(tags(variety)).containsExactly("variety");
        assertThat(tags(volleyball)).containsExactly("anime", "mood_exciting");   // 키워드 competition → 예능은 지운다
        assertThat(tags(palace)).containsExactly("miniseries");
    }

    @Test
    void 태그_규칙이_쓰는_장르가_모두_있다() {
        List<String> used = java.util.regex.Pattern.compile("genre_code in \\(([^)]*)\\)").matcher(TagRules.sql()).results()
                .flatMap(m -> java.util.Arrays.stream(m.group(1).replace("'", "").split(", "))).distinct().toList();
        assertThat(jdbc.queryForList("select code from genre", String.class)).containsAll(used);
    }

    private long tagged(String type, int tmdbId, List<Integer> tmdbGenres, String... llmTags) {
        long id = title(type, tmdbId, "작품 " + tmdbId, "Title " + tmdbId, 1.0);
        tmdbGenres.forEach(g -> jdbc.update("insert into title_genre_raw (title_id, tmdb_genre_id, name) values (?, ?, '')", id, g));
        for (String code : llmTags) {
            assertThat(jdbc.update("insert into title_tag (title_id, tag_id, source, weight) select ?, id, 'LLM', 1 from tag where code = ?",
                    id, code)).as(code).isEqualTo(1);
        }
        return id;
    }

    private List<String> tags(long titleId) {
        return jdbc.queryForList("select t.code from title_tag tt join tag t on t.id = tt.tag_id where tt.title_id = ? order by 1",
                String.class, titleId);
    }

    private List<Map<String, Object>> snapshot() {
        return jdbc.queryForList("""
                select t.id, t.norm_title, q.combined_pct, q.genre_pct,
                       (select count(*) from title_genre g where g.title_id = t.id) genres,
                       (select count(*) from title_tag g where g.title_id = t.id) tags
                from title t left join title_quality q on q.title_id = t.id order by t.id
                """);
    }

    private long step(JobExecution e, String name) {
        return e.getStepExecutions().stream().filter(s -> s.getStepName().equals(name)).findFirst().orElseThrow()
                .getWriteCount();
    }

    private double pct(long titleId) {
        return jdbc.queryForObject("select combined_pct from title_quality where title_id = ?", Double.class, titleId);
    }

    private long title(String type, int tmdbId, String titleKo, String original, double popularity) {
        return jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, tmdb_popularity, detail_fetched_at)
                values (?, ?, ?, ?, ?, now()) returning id
                """, Long.class, type, tmdbId, titleKo, original, popularity);
    }

    private void rating(long titleId, String source, double score, int votes) {
        jdbc.update("insert into rating_raw (title_id, source, score, vote_count, fetched_at) values (?, ?, ?, ?, now())",
                titleId, source, score, votes);
    }

    private JobExecution runAndWait() throws Exception {
        long id = jobs.start(NormalizeJobConfig.JOB_NAME).getId();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        JobExecution e;
        do {
            Thread.sleep(100);
            e = jobRepository.getJobExecution(id);
        } while (e.isRunning() && System.nanoTime() < deadline);
        return e;
    }
}
