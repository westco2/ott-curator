package dev.seomyeongin.ott.api;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 관리 API는 배치 코드 없이 batch_* 테이블을 읽고, 실행은 요청 큐에 넣기만 한다 */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.worker.run-on-start=false" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminJobControllerIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    long execution;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate job_request");
        long instance = jdbc.queryForObject("""
                insert into batch_job_instance (job_instance_id, version, job_name, job_key)
                values ((select coalesce(max(job_instance_id), 0) + 1 from batch_job_instance), 0, 'normalizeJob', md5(random()::text))
                returning job_instance_id""", Long.class);
        execution = jdbc.queryForObject("""
                insert into batch_job_execution (job_execution_id, version, job_instance_id, create_time, start_time, end_time,
                                                 status, exit_code, exit_message)
                values ((select coalesce(max(job_execution_id), 0) + 1 from batch_job_execution), 0, ?, now(), now(), now(),
                        'FAILED', 'FAILED', 'boom')
                returning job_execution_id""", Long.class, instance);
        jdbc.update("""
                insert into batch_step_execution (step_execution_id, version, step_name, job_execution_id, create_time, start_time,
                    status, commit_count, read_count, filter_count, write_count, read_skip_count, write_skip_count,
                    process_skip_count, rollback_count, exit_code)
                values ((select coalesce(max(step_execution_id), 0) + 1 from batch_step_execution), 0, 'normalizeStep', ?, now(), now(),
                    'FAILED', 1, 10, 1, 8, 1, 0, 1, 0, 'FAILED')""", execution);
    }

    @Test
    void 잡별_최근_실행과_단계를_보여_준다() throws Exception {
        mvc.perform(get("/api/admin/jobs").with(httpBasic("admin", "test"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.tmdbCollectJob").isArray())
                .andExpect(jsonPath("$.normalizeJob[0].id").value(execution))
                .andExpect(jsonPath("$.normalizeJob[0].status").value("FAILED"));
        mvc.perform(get("/api/admin/jobs/executions/" + execution).with(httpBasic("admin", "test"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobName").value("normalizeJob"))
                .andExpect(jsonPath("$.exitDescription").value("boom"))
                .andExpect(jsonPath("$.steps[0].name").value("normalizeStep"))
                .andExpect(jsonPath("$.steps[0].writeCount").value(8))
                .andExpect(jsonPath("$.steps[0].skipCount").value(2));
        mvc.perform(get("/api/admin/jobs/executions/999999").with(httpBasic("admin", "test"))).andExpect(status().isNotFound());
    }

    @Test
    void 실행과_재시작은_요청_큐에_넣기만_한다() throws Exception {
        mvc.perform(post("/api/admin/jobs/reviewAnalyzeJob").param("limit", "5").with(httpBasic("admin", "test")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobName").value("reviewAnalyzeJob"))
                .andExpect(jsonPath("$.maxItems").value(5))
                .andExpect(jsonPath("$.pickedAt").doesNotExist());
        mvc.perform(post("/api/admin/jobs/executions/" + execution + "/restart").with(httpBasic("admin", "test")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobName").value("normalizeJob"))
                .andExpect(jsonPath("$.restartExecutionId").value(execution));
        mvc.perform(post("/api/admin/jobs/nope").with(httpBasic("admin", "test"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/jobs/executions/999999/restart").with(httpBasic("admin", "test")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/jobs/requests").with(httpBasic("admin", "test"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }
}
