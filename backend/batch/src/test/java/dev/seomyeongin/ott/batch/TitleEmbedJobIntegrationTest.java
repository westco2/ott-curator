package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.embed.Embedder;

/** 임베딩 잡: 글을 만들어 임베딩하고, 글이 그대로면 다음 실행에서 건너뛴다. 모델만 가짜. */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class TitleEmbedJobIntegrationTest {

    @MockitoBean
    Embedder embedder;
    @Autowired
    JobRunService jobs;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    JdbcTemplate jdbc;

    long movie;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, person cascade");
        movie = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, overview, release_date, origin_countries,
                                   tmdb_popularity, detail_fetched_at)
                values ('MOVIE', 1, '기생충', 'Parasite', '반지하 가족 이야기', '2019-05-30', '{KR}', 100, now()) returning id
                """, Long.class);
        jdbc.update("insert into person (id, name) values (1, '봉준호'), (2, '송강호')");
        jdbc.update("insert into title_credit (title_id, person_id, ord, role) values (?, 1, 0, 'DIRECTOR'), (?, 2, 0, 'CAST')", movie, movie);
        when(embedder.model()).thenReturn("fake");
        when(embedder.embed(anyList())).thenAnswer(inv -> {
            List<String> texts = inv.getArgument(0);
            return texts.stream().map(t -> {
                float[] v = new float[Embedder.DIMENSIONS];
                v[0] = 1;
                return v;
            }).toList();
        });
    }

    @Test
    void 작품_글을_임베딩하고_글이_그대로면_건너뛴다() throws Exception {
        assertThat(runAndWait().getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(jdbc.queryForObject("select count(*) from title_embedding where title_id = ?", Integer.class, movie)).isEqualTo(1);
        org.mockito.ArgumentCaptor<List<String>> texts = org.mockito.ArgumentCaptor.captor();
        verify(embedder).embed(texts.capture());
        assertThat(texts.getValue().getFirst())
                .doesNotContain("기생충", "Parasite")   // 제목 낱말이 유사도를 끌어올리지 않게
                .contains("영화, 2019년", "나라: KR", "감독·제작: 봉준호", "출연: 송강호", "줄거리: 반지하 가족 이야기");

        runAndWait();
        verify(embedder, times(1)).embed(anyList());   // 바뀐 게 없으면 다시 부르지 않는다

        jdbc.update("update title set overview = '새 줄거리' where id = ?", movie);
        runAndWait();
        verify(embedder, times(2)).embed(anyList());
    }

    private JobExecution runAndWait() throws Exception {
        long id = jobs.start(TitleEmbedJobConfig.JOB_NAME, null).getId();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        JobExecution e;
        do {
            Thread.sleep(100);
            e = jobRepository.getJobExecution(id);
        } while (e.isRunning() && System.nanoTime() < deadline);
        return e;
    }
}
