package dev.seomyeongin.ott.ops;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 작업 서버: 홈에 보일 데이터를 바꿨다고 웹 서버에 알린다 (홈 화면 코드는 모른다) */
@Component
public class HomeChangePublisher {

    private final JdbcTemplate jdbc;

    public HomeChangePublisher(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void publish() {
        jdbc.execute("notify " + HomeChange.CHANNEL);
    }
}
