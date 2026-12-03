package dev.seomyeongin.ott.auth;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 첫 계정(id 1, 지금까지의 표시가 모두 들어 있는 주인 계정)에 아직 비밀번호가 없으면 정해 준다.
 * OTT_OWNER_USERNAME · OTT_OWNER_PASSWORD · OTT_OWNER_NAME이 있으면 그 값으로,
 * 비밀번호가 없으면 임시 비밀번호를 만들어 로그에 한 번 출력한다 (로그인한 뒤 내 목록 > 계정에서 바꾼다).
 */
@Component
public class OwnerAccountInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OwnerAccountInitializer.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final String username;
    private final String password;
    private final String name;

    public OwnerAccountInitializer(JdbcClient jdbc, PasswordEncoder encoder,
            @Value("${ott.auth.owner-username:owner}") String username,
            @Value("${ott.auth.owner-password:}") String password,
            @Value("${ott.auth.owner-name:나}") String name) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.username = AppUserService.normalize(username);
        this.password = password;
        this.name = name;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean needsPassword = jdbc.sql("select password_hash is null from app_user where id = 1").query(Boolean.class)
                .optional().orElse(false);
        if (!needsPassword) {
            return;
        }
        String pw = password;
        if (pw == null || pw.isBlank()) {
            pw = UUID.randomUUID().toString().substring(0, 12);
            log.warn("주인 계정 '{}'의 임시 비밀번호: {} (로그인한 뒤 내 목록 > 계정에서 바꾸세요)", username, pw);
        }
        if (!AppUserService.USERNAME.matcher(username).matches()) {
            throw new IllegalStateException("OTT_OWNER_USERNAME은 영어 소문자 · 숫자 · _ 로 3~20자: " + username);
        }
        jdbc.sql("update app_user set username = ?, display_name = ?, password_hash = ? where id = 1")
                .params(username, name, encoder.encode(pw)).update();
        log.info("주인 계정 '{}' 준비 완료", username);
    }
}
