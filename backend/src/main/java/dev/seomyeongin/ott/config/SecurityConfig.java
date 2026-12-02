package dev.seomyeongin.ott.config;

import static org.springframework.security.config.Customizer.withDefaults;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Step 1: 조회 API는 열어 두고, 수집 잡을 실행하는 관리 API(/api/admin/**)만 HTTP Basic으로 막는다.
 * 선호 표시가 생기는 Step 5에서 세션 로그인으로 바꾼다.
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                .httpBasic(withDefaults())
                .csrf(csrf -> csrf.disable())   // 지금은 쿠키 세션을 쓰지 않는 Basic 인증뿐
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(OttProperties props, PasswordEncoder encoder) {
        String password = props.admin().password();
        if (password == null || password.isBlank()) {
            password = UUID.randomUUID().toString();
            log.warn("OTT_ADMIN_PASSWORD가 없어 임시 관리자 비밀번호를 만들었습니다: {}", password);
        }
        return new InMemoryUserDetailsManager(User.withUsername(props.admin().username())
                .password(encoder.encode(password))
                .roles("ADMIN")
                .build());
    }
}
