package dev.seomyeongin.ott.api;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 잡 실행 기록 (Spring Batch가 남기는 batch_* 테이블을 읽기만). 웹 서버는 배치 코드 없이 이것으로 관리 API를 보여 준다.
 */
@Repository
public class BatchHistory {

    public record StepView(String name, String status, long readCount, long writeCount, long filterCount,
            long skipCount, LocalDateTime startTime, LocalDateTime endTime) {
    }

    public record ExecutionView(long id, String jobName, String status, String exitCode, String exitDescription,
            LocalDateTime startTime, LocalDateTime endTime, List<StepView> steps) {
    }

    private static final String EXECUTIONS = """
            select e.job_execution_id, i.job_name, e.status, e.exit_code, e.exit_message, e.start_time, e.end_time
            from batch_job_execution e join batch_job_instance i on i.job_instance_id = e.job_instance_id
            """;

    private final JdbcClient jdbc;

    public BatchHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 잡별 최근 실행 (최신 먼저) */
    public List<ExecutionView> recent(String jobName, int count) {
        return jdbc.sql(EXECUTIONS + " where i.job_name = ? order by e.job_execution_id desc limit ?")
                .params(jobName, count).query(this::row).list().stream().map(this::withSteps).toList();
    }

    public Optional<ExecutionView> execution(long id) {
        return jdbc.sql(EXECUTIONS + " where e.job_execution_id = ?").param(id).query(this::row).optional().map(this::withSteps);
    }

    private ExecutionView row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        String description = rs.getString(5) == null ? "" : rs.getString(5);
        return new ExecutionView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                description.length() > 500 ? description.substring(0, 500) + "…" : description,
                rs.getObject(6, LocalDateTime.class), rs.getObject(7, LocalDateTime.class), List.of());
    }

    private ExecutionView withSteps(ExecutionView e) {
        List<StepView> steps = jdbc.sql("""
                select step_name, status, read_count, write_count, filter_count,
                       read_skip_count + write_skip_count + process_skip_count, start_time, end_time
                from batch_step_execution where job_execution_id = ? order by step_execution_id""")
                .param(e.id())
                .query((rs, i) -> new StepView(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getLong(6), rs.getObject(7, LocalDateTime.class), rs.getObject(8, LocalDateTime.class)))
                .list();
        return new ExecutionView(e.id(), e.jobName(), e.status(), e.exitCode(), e.exitDescription(), e.startTime(),
                e.endTime(), steps);
    }

    /** 최근 새벽 파이프라인 */
    public List<Map<String, Object>> pipelineRuns(int count) {
        return jdbc.sql("select day, started_at, finished_at, done, failed from pipeline_run order by day desc limit ?")
                .param(count).query((rs, i) -> {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("day", rs.getObject(1, java.time.LocalDate.class));
                    m.put("startedAt", rs.getObject(2, java.time.OffsetDateTime.class));
                    m.put("finishedAt", rs.getObject(3, java.time.OffsetDateTime.class));
                    m.put("done", List.of((String[]) rs.getArray(4).getArray()));
                    m.put("failed", List.of((String[]) rs.getArray(5).getArray()));
                    return m;
                }).list();
    }
}
