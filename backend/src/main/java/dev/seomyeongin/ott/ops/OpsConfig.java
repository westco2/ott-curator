package dev.seomyeongin.ott.ops;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpsConfig {

    @Bean
    AppRole appRole(@Value("${ott.role:all}") String role) {
        return AppRole.of(role);
    }
}
