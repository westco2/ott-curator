package dev.seomyeongin.ott.api;

import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.sql.Connection;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import dev.seomyeongin.ott.TestcontainersConfiguration;
import dev.seomyeongin.ott.ops.HomeChange;

/** 작업 서버가 NOTIFY를 보내면 웹 서버가 홈 캐시를 비운다 (보내는 쪽은 batch 모듈 테스트) */
@SpringBootTest(properties = "ott.admin.password=test")
@Import(TestcontainersConfiguration.class)
class HomeChangeListenerIntegrationTest {

    @MockitoSpyBean
    HomeRows home;
    @Autowired
    DataSource dataSource;

    @Test
    void 신호를_받으면_홈_캐시를_비운다() throws Exception {
        verify(home, timeout(5_000).atLeastOnce()).evict();   // 뜨면서 붙자마자 한 번 (그사이 놓친 신호 대비)
        Thread.sleep(500);
        clearInvocations(home);
        try (Connection other = dataSource.getConnection()) {
            other.createStatement().execute("notify " + HomeChange.CHANNEL);
        }
        verify(home, timeout(15_000)).evict();
    }
}
