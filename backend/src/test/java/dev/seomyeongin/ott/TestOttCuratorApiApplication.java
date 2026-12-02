package dev.seomyeongin.ott;

import org.springframework.boot.SpringApplication;

public class TestOttCuratorApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(OttCuratorApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
