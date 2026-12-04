package dev.seomyeongin.ott.ops;

import java.sql.Connection;
import java.sql.Statement;

import javax.sql.DataSource;

import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.api.HomeRows;

/**
 * 홈 캐시 비우기 신호. 배치가 홈에 보일 데이터를 바꾸면 publish() → 같은 서버의 캐시를 비우고 Postgres NOTIFY를 보낸다.
 * 웹 서버(WEB)는 LISTEN하고 있다가 받으면 자기 캐시를 비운다 (Redis 없이 같은 DB로 서버끼리 알린다).
 * 연결이 끊겼다가 다시 붙으면 그사이 놓친 신호가 있을 수 있으니 한 번 비운다.
 */
@Component
public class HomeChangeSignal implements ApplicationRunner, DisposableBean {

    static final String CHANNEL = "home_changed";
    private static final Logger log = LoggerFactory.getLogger(HomeChangeSignal.class);

    private final HomeRows home;
    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final AppRole role;
    private volatile boolean stopped;

    public HomeChangeSignal(@Lazy HomeRows home, JdbcTemplate jdbc, DataSource dataSource, AppRole role) {
        this.home = home;
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.role = role;
    }

    public void publish() {
        home.evict();
        jdbc.execute("notify " + CHANNEL);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (role == AppRole.WEB) {
            Thread.ofVirtual().name("home-listen").start(this::listen);
        }
    }

    void listen() {
        while (!stopped) {
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
                st.execute("listen " + CHANNEL);
                home.evict();
                PGConnection pg = c.unwrap(PGConnection.class);
                log.info("홈 캐시 신호 대기 ({})", CHANNEL);
                while (!stopped) {
                    PGNotification[] got = pg.getNotifications(10_000);
                    if (got != null && got.length > 0) {
                        home.evict();
                        log.debug("홈 캐시 비움 (신호 {}개)", got.length);
                    }
                }
            } catch (Exception e) {
                if (stopped) {
                    return;
                }
                log.warn("홈 캐시 신호 연결이 끊겨 10초 뒤 다시 붙어요: {}", e.getMessage());
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    @Override
    public void destroy() {
        stopped = true;
    }
}
