package dev.seomyeongin.ott.auth;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 포트폴리오 방문자용 체험 계정 (OTT_DEMO_ENABLED=true일 때만).
 * 비밀번호 없이 "체험 계정으로 둘러보기" 버튼으로 들어오고, 좋아요 몇 편이 미리 들어 있어 추천까지 바로 볼 수 있다.
 * 누가 무엇을 눌렀든 매일 새벽과 서버가 뜰 때 처음 상태로 되돌린다. 비밀번호 변경은 막는다.
 */
@Component
public class DemoAccount implements ApplicationRunner {

    public static final String USERNAME = "demo";
    private static final Logger log = LoggerFactory.getLogger(DemoAccount.class);

    /** 처음 좋아요: 투표가 충분한 인기작 중 드라마 · 영화 섞어서 (추천은 좋아요 3편부터) */
    private static final String SEED = """
            (select t.id from title t join rating_raw r on r.title_id = t.id and r.source = 'TMDB' and r.vote_count >= 3000
              where t.type = 'TV' and t.poster_path is not null order by t.tmdb_popularity desc nulls last limit 3)
            union all
            (select t.id from title t join rating_raw r on r.title_id = t.id and r.source = 'TMDB' and r.vote_count >= 3000
              where t.type = 'MOVIE' and t.poster_path is not null order by t.tmdb_popularity desc nulls last limit 2)
            """;

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final boolean enabled;

    public DemoAccount(JdbcClient jdbc, PasswordEncoder encoder, @Value("${ott.auth.demo-enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public static boolean isDemo(AppPrincipal p) {
        return p != null && USERNAME.equals(p.username());
    }

    /**
     * 체험 계정 (없으면 만든다). 비밀번호는 아무도 모르는 임의 값의 해시 → 비밀번호로는 로그인할 수 없다.
     * ({noop}… 같은 고정 문자열은 비밀번호 인코더가 그대로 받아 주므로 쓰면 안 된다)
     */
    public AppPrincipal principal() {
        jdbc.sql("""
                insert into app_user (username, display_name, password_hash) values (?, '체험', ?)
                on conflict (username) do nothing""")
                .params(USERNAME, encoder.encode(java.util.UUID.randomUUID().toString())).update();
        return jdbc.sql("select id, username, display_name, password_hash from app_user where username = ?").param(USERNAME)
                .query((rs, i) -> new AppPrincipal(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .single();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (enabled) {
            reset();
        }
    }

    @Scheduled(cron = "${ott.schedule.demo-reset-cron:0 30 4 * * *}")
    public void scheduledReset() {
        if (enabled) {
            reset();
        }
    }

    /** 표시 · 목록 · 구독을 지우고 처음 좋아요를 다시 넣는다 */
    @Transactional
    public void reset() {
        long id = principal().id();
        for (String table : List.of("user_reaction", "user_watched", "user_subscription")) {
            jdbc.sql("delete from " + table + " where user_id = ?").param(id).update();
        }
        int liked = jdbc.sql("insert into user_reaction (user_id, title_id, reaction) select ?, id, 'LIKE' from (" + SEED + ") s")
                .param(id).update();
        log.info("체험 계정 초기화: 좋아요 {}편", liked);
    }
}
