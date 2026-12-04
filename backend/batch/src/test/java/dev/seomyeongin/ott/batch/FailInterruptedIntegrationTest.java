package dev.seomyeongin.ott.batch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 작업 서버가 뜰 때: 서버가 꺼져 STARTED로 남은 실행만 FAILED로 (이어서 재시작할 수 있게) */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.worker.run-on-start=false" })
@Import(TestcontainersConfiguration.class)
class FailInterruptedIntegrationTest {

    @Autowired
    JobRunService jobs;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 끊긴_실행만_FAILED로() {
        jdbc.update("insert into batch_job_instance (job_instance_id, version, job_name, job_key) values (9001, 0, 'reviewAnalyzeJob', 'k9001')");
        jdbc.update("""
                insert into batch_job_execution (job_execution_id, version, job_instance_id, create_time, start_time, status, exit_code)
                values (9001, 1, 9001, now(), now(), 'STARTED', 'UNKNOWN'), (9002, 1, 9001, now(), now(), 'COMPLETED', 'COMPLETED')""");
        jdbc.update("""
                insert into batch_step_execution (step_execution_id, version, step_name, job_execution_id, create_time, start_time, status)
                values (9001, 1, 'reviewClassifyStep', 9001, now(), now(), 'STARTED')""");

        assertThat(jobs.failInterrupted()).isEqualTo(1);
        assertThat(jdbc.queryForList("select status from batch_job_execution where job_execution_id in (9001, 9002) order by 1", String.class))
                .containsExactly("COMPLETED", "FAILED");
        assertThat(jdbc.queryForObject("select status from batch_step_execution where step_execution_id = 9001", String.class)).isEqualTo("FAILED");
    }
}
