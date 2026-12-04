package dev.seomyeongin.ott.api;

import java.sql.Connection;
import java.sql.Statement;

import javax.sql.DataSource;

import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.ops.HomeChange;

/**
 * 웹 서버: 작업 서버의 홈 변경 신호(LISTEN)를 받으면 홈 캐시를 비운다.
 * 연결이 끊겼다가 다시 붙으면 그사이 놓친 신호가 있을 수 있으니 한 번 비운다.
 */
@Component
public class HomeChangeListener implements ApplicationRunner, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(HomeChangeListener.class);

    private final HomeRows home;
    private final DataSource dataSource;
    private final boolean enabled;
    private volatile boolean stopped;

    public HomeChangeListener(HomeRows home, DataSource dataSource, @Value("${ott.home.listen:true}") boolean enabled) {
        this.home = home;
        this.dataSource = dataSource;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (enabled) {
            Thread.ofVirtual().name("home-listen").start(this::listen);
        }
    }

    void listen() {
        while (!stopped) {
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
                st.execute("listen " + HomeChange.CHANNEL);
                home.evict();
                PGConnection pg = c.unwrap(PGConnection.class);
                log.info("홈 캐시 신호 대기 ({})", HomeChange.CHANNEL);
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
