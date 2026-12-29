package dev.seomyeongin.ott.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 백업 스크립트를 부르고 결과를 읽는 쪽. 스크립트 자체(scripts/macos/backup-db.sh)는 실제 DB로 확인한다 */
class DbBackupTest {

    @TempDir
    Path dir;

    @Test
    void 스크립트가_비어_있으면_하지_않는다() {
        assertThat(new DbBackup("").enabled()).isFalse();
        assertThat(new DbBackup(" ").enabled()).isFalse();
        assertThat(new DbBackup("/백업 폴더/backup.sh").enabled()).isTrue();
    }

    @Test
    void 마지막에_찍은_줄을_돌려준다() throws Exception {
        assertThat(backup("echo 백업 시작; echo '228MB, 백업 3개 보관'; echo").run()).isEqualTo("228MB, 백업 3개 보관");
    }

    @Test
    void 실패하면_이유를_담아_던진다() throws Exception {
        DbBackup failing = backup("echo '디스크가 꽉 참' >&2; exit 3");
        assertThatThrownBy(failing::run).isInstanceOf(IOException.class).hasMessage("종료 코드 3 디스크가 꽉 참");
    }

    private DbBackup backup(String script) throws IOException {
        Path file = Files.writeString(dir.resolve("back up.sh"), "#!/bin/sh\n" + script + "\n");   // 띄어쓰기 있는 경로도
        assertThat(file.toFile().setExecutable(true)).isTrue();
        return new DbBackup(file.toString());
    }
}
