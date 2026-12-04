plugins {
	`java-library`
	`java-test-fixtures`
}

dependencies {
	api("org.springframework.boot:spring-boot-starter-data-jpa")
	api("org.springframework.boot:spring-boot-starter-flyway")
	api("org.springframework.boot:spring-boot-starter-restclient")
	api("org.flywaydb:flyway-database-postgresql")
	api("org.postgresql:postgresql")   // LISTEN/NOTIFY (작업 서버 → 웹 서버 홈 캐시 비우기)

	// 두 서버의 통합 테스트가 같이 쓰는 pgvector Postgres (Testcontainers)
	testFixturesApi("org.springframework.boot:spring-boot-starter-test")
	testFixturesApi("org.springframework.boot:spring-boot-testcontainers")
	testFixturesApi("org.testcontainers:testcontainers-junit-jupiter")
	testFixturesApi("org.testcontainers:testcontainers-postgresql")

	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
}
