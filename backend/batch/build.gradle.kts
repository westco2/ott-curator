plugins {
	id("org.springframework.boot")
}

dependencies {
	implementation(project(":core"))
	// JDBC 잡 저장소: 실행 이력 보관, 실패한 잡을 이어서 재시작
	implementation("org.springframework.boot:spring-boot-starter-batch-jdbc")
	// Claude: 모호한 리뷰 재판정 · 작품 한줄평 (공식 SDK)
	implementation("com.anthropic:anthropic-java:3.3.0")

	testImplementation(testFixtures(project(":core")))
	testImplementation("org.springframework.boot:spring-boot-starter-batch-test")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
}

tasks.bootJar {
	archiveFileName = "batch.jar"
}
