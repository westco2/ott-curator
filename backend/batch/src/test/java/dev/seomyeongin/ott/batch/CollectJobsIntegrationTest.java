package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbApiException;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverItem;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverPage;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.ProviderItem;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.ProviderList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 Postgres(pgvector)에서 수집 잡 전체를 돌린다. TMDB 호출만 가짜로 바꾼다. */
@SpringBootTest(properties = { "ott.tmdb.api-key=test-key", "ott.admin.password=test" })
@Import(TestcontainersConfiguration.class)
class CollectJobsIntegrationTest {

    static final int NETFLIX = 8;
    static final int WAVVE = 356;
    static final int GOOGLE_PLAY = 3;      // 수집 대상 아님
    static final int NETFLIX_ADS = 1796;   // 이름이 비슷하지만 수집 대상 아님

    @TempDir
    static Path dataDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("ott.imdb.data-dir", dataDir::toString);
        registry.add("ott.tmdb.provider-names", () -> "Netflix,wavve");
    }

    @MockitoBean
    TmdbClient tmdb;

    @Autowired
    JobRunService jobs;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    JdbcTemplate jdbc;

    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void stubTmdb() throws IOException {
        jdbc.execute("truncate title, provider, person cascade");
        given(tmdb.region()).willReturn("KR");
        ProviderList providers = new ProviderList(List.of(
                provider(NETFLIX, "Netflix", 1), provider(WAVVE, "wavve", 2),
                provider(GOOGLE_PLAY, "Google Play Movies", 5), provider(NETFLIX_ADS, "Netflix basic with Ads", 9)));
        given(tmdb.watchProviders(any())).willReturn(providers);
        given(tmdb.discover(any(), anyInt(), anyInt())).willReturn(new DiscoverPage(1, 0, 0, List.of()));
        given(tmdb.discover(TitleType.MOVIE, NETFLIX, 1)).willReturn(page(new DiscoverItem(496243, "기생충", null, "/p.jpg", 35.5)));
        given(tmdb.discover(TitleType.TV, NETFLIX, 1)).willReturn(page(new DiscoverItem(93405, null, "오징어 게임", "/s.jpg", 120.1)));
        given(tmdb.detail(TitleType.MOVIE, 496243)).willReturn(fixture("movie-detail.json"));
        given(tmdb.detail(TitleType.TV, 93405)).willReturn(fixture("tv-detail.json"));
        given(tmdb.reviews(TitleType.MOVIE, 496243)).willReturn(fixture("movie-detail.json").path("reviews"));
        given(tmdb.reviews(TitleType.TV, 93405)).willReturn(fixture("tv-detail.json").path("reviews"));
    }

    @Test
    void TMDB_수집_잡이_OTT_작품_상세_평점_리뷰를_저장한다() throws Exception {
        JobExecution execution = runAndWait(TmdbCollectJobConfig.JOB_NAME);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(jdbc.queryForList("select id from provider where enabled order by id", Integer.class))
                .containsExactly(NETFLIX, WAVVE);

        long movieId = titleId(TitleType.MOVIE, 496243);
        assertThat(jdbc.queryForMap("select title_ko, title_en, imdb_id, runtime_minutes, detail_fetched_at from title where id = ?", movieId))
                .containsEntry("title_ko", "기생충").containsEntry("title_en", "Parasite").containsEntry("imdb_id", "tt6751668").containsEntry("runtime_minutes", 132)
                .extractingByKey("detail_fetched_at").isNotNull();
        // 수집 대상 OTT만: Google Play(대여)는 provider 테이블엔 있지만 enabled가 아니라 제외
        assertThat(offers(movieId)).containsExactlyInAnyOrder(NETFLIX + ":FLATRATE", WAVVE + ":FLATRATE");
        assertThat(offers(titleId(TitleType.TV, 93405))).containsExactly(NETFLIX + ":FLATRATE");

        assertThat(jdbc.queryForObject("select score from rating_raw where title_id = ? and source = 'TMDB'", Double.class, movieId))
                .isEqualTo(8.5);
        assertThat(jdbc.queryForList("select name from person p join title_credit c on c.person_id = p.id "
                + "where c.title_id = ? and c.role = 'DIRECTOR'", String.class, movieId)).containsExactly("봉준호");
        assertThat(jdbc.queryForObject("select count(*) from review_raw where title_id = ?", Integer.class, movieId)).isEqualTo(1);
        assertThat(jdbc.queryForList("select name from title_genre_raw where title_id = ? order by tmdb_genre_id", String.class, movieId))
                .containsExactly("코미디", "스릴러");
    }

    @Test
    void 다시_수집하면_내려간_OTT는_지우고_처음_본_시각은_유지하며_삭제된_작품은_지운다() throws Exception {
        runAndWait(TmdbCollectJobConfig.JOB_NAME);
        long movieId = titleId(TitleType.MOVIE, 496243);
        Object firstSeen = jdbc.queryForObject(
                "select first_seen_at from title_provider where title_id = ? and provider_id = ?", Object.class, movieId, NETFLIX);

        // 웨이브에서 내려가고, 드라마는 TMDB에서 삭제됨
        ObjectNode movie = (ObjectNode) fixture("movie-detail.json");
        ((ObjectNode) movie.path("watch/providers").path("results").path("KR"))
                .set("flatrate", json.readTree("[{\"provider_id\": 8}]"));
        given(tmdb.detail(TitleType.MOVIE, 496243)).willReturn(movie);
        given(tmdb.detail(TitleType.TV, 93405)).willThrow(new TmdbApiException(404, "not found"));
        jdbc.update("update title set detail_fetched_at = null");

        assertThat(runAndWait(TmdbCollectJobConfig.JOB_NAME).getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(offers(movieId)).containsExactly(NETFLIX + ":FLATRATE");
        assertThat(jdbc.queryForObject("select first_seen_at from title_provider where title_id = ? and provider_id = ?",
                Object.class, movieId, NETFLIX)).isEqualTo(firstSeen);
        assertThat(jdbc.queryForObject("select count(*) from title where type = 'TV'", Integer.class)).isZero();
    }

    @Test
    void 가족이_표시한_작품은_TMDB에서_사라져도_지우지_않고_볼_곳만_비운다() throws Exception {
        runAndWait(TmdbCollectJobConfig.JOB_NAME);
        long watched = titleId(TitleType.TV, 93405);
        jdbc.update("insert into user_watched (user_id, title_id) values (1, ?)", watched);
        given(tmdb.detail(any(), anyInt())).willThrow(new TmdbApiException(404, "not found"));
        jdbc.update("update title set detail_fetched_at = null");

        assertThat(runAndWait(TmdbCollectJobConfig.JOB_NAME).getStatus()).isEqualTo(BatchStatus.COMPLETED);

        assertThat(jdbc.queryForList("select id from title", Long.class)).containsExactly(watched);   // 표시 없는 기생충은 지운다
        assertThat(jdbc.queryForObject("select count(*) from user_watched where title_id = ?", Integer.class, watched)).isEqualTo(1);
        assertThat(offers(watched)).isEmpty();
        assertThat(jdbc.queryForObject("select detail_fetched_at is not null from title where id = ?", Boolean.class, watched))
                .isTrue();   // 매일 밤 다시 묻지 않는다
    }

    @Test
    void IMDb_잡은_우리_DB에_있는_작품의_평점만_반영한다() throws Exception {
        runAndWait(TmdbCollectJobConfig.JOB_NAME);
        writeEpisodesFile("");
        writeRatingsFile("""
                tconst\taverageRating\tnumVotes
                tt0000001\t5.7\t2100
                tt6751668\t8.5\t1000000
                tt10919420\t8.0\t600000
                tt9999999\t7.0\t10
                """);

        JobExecution execution = runAndWait(ImdbRatingsJobConfig.JOB_NAME);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        StepExecution importStep = execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().equals("imdbImportStep")).findFirst().orElseThrow();
        assertThat(importStep.getReadCount()).isEqualTo(4);
        assertThat(importStep.getFilterCount()).isEqualTo(2);
        assertThat(importStep.getWriteCount()).isEqualTo(2);
        assertThat(jdbc.queryForMap("select score, vote_count from rating_raw where title_id = ? and source = 'IMDB'",
                titleId(TitleType.MOVIE, 496243)))
                .containsEntry("vote_count", 1000000);
    }

    @Test
    void 드라마_시즌별로_TMDB_시즌_점수와_IMDb_에피소드_평균을_모은다() throws Exception {
        runAndWait(TmdbCollectJobConfig.JOB_NAME);
        long squidGame = titleId(TitleType.TV, 93405);
        // TMDB: 시즌 0~3, 투표 없는 시즌(0.0)은 null
        assertThat(jdbc.queryForList("select season_number || ':' || coalesce(tmdb_score::text, '-') from title_season where title_id = ? order by season_number",
                String.class, squidGame)).containsExactly("0:-", "1:7.90", "2:7.20", "3:-");

        writeEpisodesFile("""
                tt0000101\ttt10919420\t1\t1
                tt0000102\ttt10919420\t1\t2
                tt0000201\ttt10919420\t2\t1
                tt0000301\ttt10919420\t\\N\t\\N
                tt0000401\ttt10919420\t4\t1
                tt0000999\ttt0000001\t1\t1
                """);
        writeRatingsFile("""
                tconst\taverageRating\tnumVotes
                tt10919420\t8.0\t600000
                tt0000101\t8.0\t1000
                tt0000102\t9.0\t500
                tt0000201\t7.0\t300
                tt0000301\t6.0\t100
                tt0000401\t8.0\t1000
                tt0000999\t5.0\t100
                """);
        JobExecution execution = runAndWait(ImdbRatingsJobConfig.JOB_NAME);
        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        // 시즌 번호 없는 에피소드 · 모르는 시리즈의 에피소드는 버린다
        assertThat(jdbc.queryForList("select tconst from imdb_episode order by 1", String.class))
                .containsExactly("tt0000101", "tt0000102", "tt0000201", "tt0000401");
        // 시즌 1 = (8.0 + 9.0) / 2 (투표 가중 아님), 시즌 4는 IMDb에만 있음
        assertThat(jdbc.queryForList("""
                select season_number || ':' || coalesce(tmdb_score::text, '-') || ':' || coalesce(imdb_score::text, '-')
                       || ':' || coalesce(imdb_votes::text, '-') || ':' || coalesce(imdb_rated_episodes::text, '-')
                from title_season where title_id = ? order by season_number
                """, String.class, squidGame))
                .containsExactly("0:-:-:-:-", "1:7.90:8.50:1500:2", "2:7.20:7.00:300:1", "3:-:-:-:-", "4:-:8.00:1000:1");
    }

    // ---- helpers

    private JobExecution runAndWait(String jobName) throws Exception {
        long id = jobs.start(jobName).getId();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        JobExecution e;
        do {
            Thread.sleep(100);
            e = jobRepository.getJobExecution(id);
        } while (e.isRunning() && System.nanoTime() < deadline);
        return e;
    }

    private long titleId(TitleType type, int tmdbId) {
        return jdbc.queryForObject("select id from title where type = ? and tmdb_id = ?", Long.class, type.name(), tmdbId);
    }

    private List<String> offers(long titleId) {
        return jdbc.queryForList("select provider_id || ':' || monetization from title_provider where title_id = ?",
                String.class, titleId);
    }

    private void writeEpisodesFile(String rows) throws IOException {
        writeGzip("imdb/title.episode.tsv.gz", "tconst\tparentTconst\tseasonNumber\tepisodeNumber\n" + rows);
    }

    private void writeGzip(String relative, String content) throws IOException {
        Path file = dataDir.resolve(relative);   // 방금 만든 파일이라 다운로드 단계는 건너뜀
        Files.createDirectories(file.getParent());
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeRatingsFile(String tsv) throws IOException {
        Path file = dataDir.resolve("imdb/title.ratings.tsv.gz");   // 방금 만든 파일이라 다운로드 단계는 건너뜀
        Files.createDirectories(file.getParent());
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(tsv.getBytes(StandardCharsets.UTF_8));
        }
    }

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/tmdb/" + name)) {
            return json.readTree(in);
        }
    }

    private static ProviderItem provider(int id, String name, int priority) {
        return new ProviderItem(id, name, "/logo.png", Map.of("KR", priority));
    }

    private static DiscoverPage page(DiscoverItem item) {
        return new DiscoverPage(1, 1, 1, List.of(item));
    }
}
