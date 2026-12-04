package dev.seomyeongin.ott.ops;

/**
 * 홈 캐시 비우기 신호 (Postgres NOTIFY/LISTEN). 작업 서버가 홈에 보일 데이터를 바꾸면 NOTIFY(HomeChangePublisher),
 * 웹 서버는 LISTEN하고 있다가 받으면 자기 캐시를 비운다(HomeChangeListener). Redis 없이 같은 DB로 서버끼리 알린다.
 */
public final class HomeChange {

    public static final String CHANNEL = "home_changed";

    private HomeChange() {
    }
}
