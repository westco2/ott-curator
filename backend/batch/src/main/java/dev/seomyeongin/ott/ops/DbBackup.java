package dev.seomyeongin.ott.ops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * DB 백업: 정해 둔 스크립트(상시 운영은 scripts/macos/backup-db.sh)를 부른다. 새벽 파이프라인 맨 앞, 잡들이 데이터를 바꾸기 전에 돈다.
 * 비어 있으면(개발) 하지 않는다. 결과는 다른 잡처럼 pipeline_run과 알림에 남는다.
 */
@Component
public class DbBackup {

    /** pipeline_run.done · failed에 남는 이름 */
    public static final String NAME = "dbBackup";
    private static final Duration TIMEOUT = Duration.ofMinutes(15);   // 실측 약 20초

    private final String script;

    public DbBackup(@Value("${ott.backup.script:}") String script) {
        this.script = script.trim();
    }

    public boolean enabled() {
        return !script.isEmpty();
    }

    /** 백업하고 스크립트가 마지막에 찍은 줄(크기 · 보관한 개수)을 돌려준다. 실패하면 그 줄을 담은 예외 */
    public String run() throws IOException, InterruptedException {
        Path output = Files.createTempFile("ott-backup", ".log");
        try {
            Process p = new ProcessBuilder(script).redirectErrorStream(true).redirectOutput(output.toFile()).start();
            if (!p.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException(TIMEOUT.toMinutes() + "분 안에 끝나지 않음");
            }
            String last = Files.readAllLines(output).stream().filter(l -> !l.isBlank()).reduce((a, b) -> b).orElse("");
            if (p.exitValue() != 0) {
                throw new IOException("종료 코드 " + p.exitValue() + " " + last);
            }
            return last;
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
