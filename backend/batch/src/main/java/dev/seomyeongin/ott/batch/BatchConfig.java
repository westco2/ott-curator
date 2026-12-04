package dev.seomyeongin.ott.batch;

import org.springframework.boot.batch.autoconfigure.BatchTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;

@Configuration
public class BatchConfig {

    /**
     * 잡 실행용 executor. 지정하면 JobOperator.start()가 바로 돌아오고(비동기) 잡은 가상 스레드에서 돈다.
     * 관리 API가 실행 ID를 즉시 돌려줄 수 있다.
     */
    @Bean
    @BatchTaskExecutor
    TaskExecutor batchTaskExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("batch-");
        executor.setVirtualThreads(true);
        return executor;
    }
}
