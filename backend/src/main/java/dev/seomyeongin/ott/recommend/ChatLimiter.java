package dev.seomyeongin.ott.recommend;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * 채팅 추천 요청 제한. 요청 하나가 로컬 모델을 10~30초 쓰므로(맥미니 한 대, 밤에는 리뷰 분석도 같은 모델),
 * 한 사람이 연달아 보내 줄을 막지 않게 한다.
 * <ul>
 *   <li>한 사람당 동시에 1건 (앞 요청이 끝나야 다음)</li>
 *   <li>한 사람당 WINDOW 안에 PER_WINDOW건</li>
 * </ul>
 * 서버 한 대라 메모리에 둔다 (재시작하면 초기화).
 */
@Component
public class ChatLimiter {

    static final int PER_WINDOW = 5;
    static final Duration WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private final Set<Long> running = new HashSet<>();
    private final Map<Long, Deque<Instant>> recent = new HashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ChatLimiter() {
        this(Clock.systemUTC());
    }

    ChatLimiter(Clock clock) {
        this.clock = clock;
    }

    /** 받을 수 있으면 빈 값, 아니면 사용자에게 보여 줄 이유. 받았으면 끝난 뒤 반드시 release */
    public synchronized Optional<String> acquire(long userId) {
        if (running.contains(userId)) {
            return Optional.of("앞의 요청을 아직 고르고 있어요. 끝나면 다시 보내 주세요.");
        }
        Instant now = clock.instant();
        Deque<Instant> times = recent.computeIfAbsent(userId, k -> new ArrayDeque<>());
        while (!times.isEmpty() && !times.peekFirst().isAfter(now.minus(WINDOW))) {
            times.pollFirst();
        }
        if (times.size() >= PER_WINDOW) {
            long wait = Math.max(1, Duration.between(now, times.peekFirst().plus(WINDOW)).toSeconds());
            return Optional.of("요청이 너무 잦아요. " + wait + "초 뒤에 다시 보내 주세요.");
        }
        times.addLast(now);
        running.add(userId);
        return Optional.empty();
    }

    public synchronized void release(long userId) {
        running.remove(userId);
    }
}
