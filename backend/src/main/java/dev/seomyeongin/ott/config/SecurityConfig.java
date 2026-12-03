package dev.seomyeongin.ott.config;

import static org.springframework.security.config.Customizer.withDefaults;

import java.time.Duration;
import java.util.UUID;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.rememberme.JdbcTokenRepositoryImpl;

import dev.seomyeongin.ott.auth.AppPrincipal;
import dev.seomyeongin.ott.auth.AppUserService;
import tools.jackson.databind.json.JsonMapper;

/**
 * 두 갈래:
 * <ul>
 *   <li>관리 API(/api/admin/**): 수집 잡 실행용. HTTP Basic + 관리자 계정(.env), 세션 · CSRF 없음 (curl로 부른다)</li>
 *   <li>나머지: 가족 계정 세션 로그인. 작품 조회 · 검색은 누구나, 표시 · 추천 · 내 목록은 로그인해야.
 *       "로그인 상태 유지"는 DB 토큰(persistent_logins)이라 서버를 다시 켜도 유지된다. 쿠키 세션이라 CSRF 방어를 켠다
 *       (프런트가 XSRF-TOKEN 쿠키 값을 X-XSRF-TOKEN 헤더로 보낸다).</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    static final Duration REMEMBER_ME = Duration.ofDays(90);

    /** 로그인해야 하는 API */
    static final String[] PERSONAL = { "/api/me/**", "/api/reactions", "/api/recommend/**", "/api/auth/password" };
    static final String[] PERSONAL_MARKS = { "/api/titles/*/reaction", "/api/titles/*/watchlist", "/api/titles/*/watched" };

    @Bean
    @Order(1)
    SecurityFilterChain adminChain(HttpSecurity http, OttProperties props, PasswordEncoder encoder) throws Exception {
        String password = props.admin().password();
        if (password == null || password.isBlank()) {
            password = UUID.randomUUID().toString();
            log.warn("OTT_ADMIN_PASSWORD가 없어 임시 관리자 비밀번호를 만들었습니다: {}", password);
        }
        InMemoryUserDetailsManager admins = new InMemoryUserDetailsManager(User.withUsername(props.admin().username())
                .password(encoder.encode(password)).roles("ADMIN").build());
        return http
                .securityMatcher("/api/admin/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("ADMIN"))
                .userDetailsService(admins)
                .httpBasic(withDefaults())
                .csrf(csrf -> csrf.disable())   // Basic 인증뿐, 쿠키를 쓰지 않는다
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain appChain(HttpSecurity http, AppUserService users, DataSource dataSource) throws Exception {
        JdbcTokenRepositoryImpl tokens = new JdbcTokenRepositoryImpl();
        tokens.setDataSource(dataSource);
        JsonMapper json = JsonMapper.builder().build();
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PERSONAL).authenticated()
                        .requestMatchers(HttpMethod.PUT, PERSONAL_MARKS).authenticated()
                        .requestMatchers(HttpMethod.DELETE, PERSONAL_MARKS).authenticated()
                        .anyRequest().permitAll())
                .userDetailsService(users)
                .formLogin(form -> form
                        .loginProcessingUrl("/api/auth/login")
                        .successHandler((req, res, auth) -> {
                            res.setStatus(200);
                            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            res.setCharacterEncoding("UTF-8");
                            json.writeValue(res.getWriter(), ((AppPrincipal) auth.getPrincipal()).view());
                        })
                        .failureHandler((req, res, e) -> {
                            res.setStatus(401);
                            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            res.setCharacterEncoding("UTF-8");
                            res.getWriter().write("{\"message\":\"아이디 또는 비밀번호가 맞지 않아요\"}");
                        })
                        .permitAll())
                .rememberMe(r -> r
                        .tokenRepository(tokens)
                        .userDetailsService(users)
                        .tokenValiditySeconds((int) REMEMBER_ME.toSeconds()))
                .logout(l -> l
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .csrf(csrf -> csrf.spa())
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
