package dev.seomyeongin.ott.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** ";\n"으로 나눈 SQL 묶음을 한 트랜잭션에서 실행하는 단계. 영향받은 행 수를 writeCount로 남긴다. */
final class SqlStep {

    private static final Logger log = LoggerFactory.getLogger(SqlStep.class);

    private SqlStep() {
    }

    static Step of(String name, String sql, JobRepository jobRepository, PlatformTransactionManager txManager,
            JdbcTemplate jdbc) {
        return new StepBuilder(name, jobRepository).tasklet((contribution, ctx) -> {
            long started = System.currentTimeMillis();
            int rows = 0;
            for (String statement : sql.split(";\\s*\\n")) {
                if (!statement.isBlank()) {
                    rows += jdbc.update(statement);
                }
            }
            contribution.incrementWriteCount(rows);
            log.info("{}: {}행, {}ms", name, rows, System.currentTimeMillis() - started);
            return RepeatStatus.FINISHED;
        }, txManager).build();
    }
}
