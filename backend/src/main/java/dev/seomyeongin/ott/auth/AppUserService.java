package dev.seomyeongin.ott.auth;

import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** 가족 계정: 로그인용 조회, 가입(초대 코드), 비밀번호 변경 */
@Service
public class AppUserService implements UserDetailsService {

    static final Pattern USERNAME = Pattern.compile("[a-z0-9_]{3,20}");
    static final int MIN_PASSWORD = 8;

    public static class SignupException extends RuntimeException {
        public SignupException(String message) {
            super(message);
        }
    }

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    public AppUserService(JdbcClient jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    @Override
    public AppPrincipal loadUserByUsername(String username) {
        return jdbc.sql("select id, username, display_name, password_hash from app_user where username = ?")
                .param(normalize(username))
                .query((rs, i) -> new AppPrincipal(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .optional().orElseThrow(() -> new UsernameNotFoundException("없는 계정"));
    }

    public AppPrincipal signup(String username, String displayName, String password) {
        String name = normalize(username);
        if (!USERNAME.matcher(name).matches()) {
            throw new SignupException("아이디는 영어 소문자 · 숫자 · _ 로 3~20자");
        }
        if (displayName == null || displayName.isBlank() || displayName.strip().length() > 20) {
            throw new SignupException("이름은 1~20자");
        }
        checkPassword(password);
        try {
            jdbc.sql("insert into app_user (username, display_name, password_hash) values (?, ?, ?)")
                    .params(name, displayName.strip(), encoder.encode(password)).update();
        } catch (DuplicateKeyException e) {
            throw new SignupException("이미 있는 아이디");
        }
        return loadUserByUsername(name);
    }

    /** 현재 비밀번호가 맞을 때만 바꾼다 */
    public boolean changePassword(long userId, String current, String next) {
        String hash = jdbc.sql("select password_hash from app_user where id = ?").param(userId).query(String.class).optional().orElse(null);
        if (hash == null || current == null || !encoder.matches(current, hash)) {
            return false;
        }
        checkPassword(next);
        jdbc.sql("update app_user set password_hash = ? where id = ?").params(encoder.encode(next), userId).update();
        return true;
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > 100) {
            throw new SignupException("비밀번호는 " + MIN_PASSWORD + "자 이상");
        }
    }

    static String normalize(String username) {
        return username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
    }
}
