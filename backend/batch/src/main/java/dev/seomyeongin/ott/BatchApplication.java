package dev.seomyeongin.ott;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** 작업 서버 (배치). 웹 서버 없이 뜨고, 새벽 파이프라인 · 쌓인 잡 요청을 처리한 뒤 할 일이 없으면 스스로 꺼진다 (ops.Worker) */
@SpringBootApplication
@ConfigurationPropertiesScan
public class BatchApplication {

	public static void main(String[] args) {
		SpringApplication.run(BatchApplication.class, args);
	}
}
