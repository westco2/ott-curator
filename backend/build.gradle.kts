plugins {
	id("org.springframework.boot") version "4.2.0" apply false
	id("io.spring.dependency-management") version "1.1.7" apply false
}

subprojects {
	apply(plugin = "java")
	apply(plugin = "io.spring.dependency-management")

	group = "dev.seomyeongin"
	version = "0.0.1-SNAPSHOT"

	extensions.configure<JavaPluginExtension> {
		toolchain {
			// 이 프로젝트만 Java 21 (터미널 기본은 17). 경로는 gradle.properties 참고
			languageVersion = JavaLanguageVersion.of(21)
		}
	}

	repositories {
		mavenCentral()
	}

	extensions.configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
		imports {
			mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
		}
	}

	dependencies {
		"testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
	}

	tasks.withType<Test> {
		useJUnitPlatform()
	}
}
