package dev.seomyeongin.ott.ops;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.batch.JobRunService;
import dev.seomyeongin.ott.config.OttProperties;

/**
 * 작업 서버의 일: 새벽 파이프라인 차례면 돌리고, 아니면 쌓인 잡 요청을 하나씩 처리한다.
 * <ul>
 *   <li>WORKER: launchd가 새벽 · 로그인 때 · 웹 서버 요청 때 켠다. 할 일이 없는 채로 idle-exit가 지나면 스스로 꺼진다</li>
 *   <li>ALL + 자동 수집 켬(개발): 같은 서버 안에서 계속 돈다</li>
 *   <li>Postgres advisory lock으로 잡을 실행하는 서버는 하나만 (둘이 뜨면 나중 것은 바로 끝낸다)</li>
 *   <li>뜰 때 지난번에 끊긴 실행(STARTED로 남은 것)을 FAILED로 정리 → 관리 API로 이어서 재시작할 수 있다</li>
 * </ul>
 */
@Component
public class Worker implements ApplicationRunner {

    static final long LOCK_KEY = 0x07C0_0001L;
    private static final Logger log = LoggerFactory.getLogger(Worker.class);

    private final AppRole role;
    private final OttProperties props;
    private final JobRunService jobs;
    private final NightlyPipeline pipeline;
    private final JobRequests requests;
    private final DataSource dataSource;
    private final ConfigurableApplicationContext context;
    private final Duration idleExit;
    private final boolean runOnStart;

    public Worker(AppRole role, OttProperties props, JobRunService jobs, NightlyPipeline pipeline, JobRequests requests,
            DataSource dataSource, ConfigurableApplicationContext context,
            @Value("${ott.worker.idle-exit:2m}") Duration idleExit, @Value("${ott.worker.run-on-start:true}") boolean runOnStart) {
        this.role = role;
        this.props = props;
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.requests = requests;
        this.dataSource = dataSource;
        this.context = context;
        this.idleExit = idleExit;
        this.runOnStart = runOnStart;
    }

    /** 이 서버가 잡을 실행하는가 */
    boolean active() {
        return role == AppRole.WORKER || role == AppRole.ALL && props.schedule().enabled();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (runOnStart && active()) {
            Thread.ofVirtual().name("worker").start(this::loop);
        }
    }

    void loop() {
        try (Connection lock = dataSource.getConnection()) {
            if (!tryLock(lock)) {
                log.warn("다른 서버가 이미 잡을 실행하고 있어 이 작업 서버는 끝냅니다");
                return;
            }
            int cleaned = jobs.failInterrupted();
            if (cleaned > 0) {
                log.warn("지난번에 끊긴 실행 {}개를 FAILED로 정리 (이어서 하려면 관리 API로 재시작)", cleaned);
            }
            log.info("작업 서버 시작 ({}), 할 일이 없으면 {} 뒤 종료", role, role == AppRole.WORKER ? idleExit : "종료 안 함");
            Instant idleSince = Instant.now();
            while (!Thread.currentThread().isInterrupted()) {
                if (tick()) {
                    idleSince = Instant.now();
                } else if (role == AppRole.WORKER && !idleExit.isZero()
                        && Duration.between(idleSince, Instant.now()).compareTo(idleExit) > 0) {
                    log.info("할 일이 없어 작업 서버를 끕니다");
                    break;
                }
                Thread.sleep(5_000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("작업 서버 오류", e);
        } finally {
            if (role == AppRole.WORKER) {
                System.exit(SpringApplication.exit(context, () -> 0));
            }
        }
    }

    /** 한 번 확인: 파이프라인 차례면 돌리고, 아니면 쌓인 요청 하나. 일했으면 true */
    public boolean tick() {
        LocalDateTime now = LocalDateTime.now();
        if (props.schedule().enabled() && pipeline.due(now)) {
            pipeline.run(now.toLocalDate());
            return true;
        }
        return requests.processNext();
    }

    private static boolean tryLock(Connection c) throws java.sql.SQLException {
        try (var st = c.prepareStatement("select pg_try_advisory_lock(?)")) {
            st.setLong(1, LOCK_KEY);
            try (var rs = st.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}
