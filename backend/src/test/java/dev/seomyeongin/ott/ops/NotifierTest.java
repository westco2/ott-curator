package dev.seomyeongin.ott.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class NotifierTest {

    record Hit(String path, String contentType, String body) {
    }

    private HttpServer server;
    private final List<Hit> hits = new ArrayList<>();
    private int status = 200;
    private String base;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            hits.add(new Hit(ex.getRequestURI().getPath(), ex.getRequestHeaders().getFirst("Content-Type"),
                    new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void 텔레그램_설정이_있으면_봇으로_보낸다() {
        new Notifier(base + "/ntfy", "123:abc", "42", base).send("새벽 작업 완료", "tmdb 3분\nreview 10분");

        assertThat(hits).hasSize(1);
        Hit hit = hits.get(0);
        assertThat(hit.path()).isEqualTo("/bot123:abc/sendMessage");
        assertThat(hit.contentType()).startsWith("application/json");
        assertThat(hit.body()).contains("\"chat_id\":\"42\"").contains("새벽 작업 완료\\ntmdb 3분\\nreview 10분");
    }

    @Test
    void 텔레그램이_없으면_주소로_텍스트를_보낸다() {
        new Notifier(base + "/ntfy", "", "", base).send("잡 COMPLETED", "요청 #1 normalizeJob");

        assertThat(hits).extracting(Hit::path).containsExactly("/ntfy");
        assertThat(hits.get(0).body()).isEqualTo("잡 COMPLETED\n요청 #1 normalizeJob");
    }

    @Test
    void 아무_설정이_없으면_보내지_않는다() {
        new Notifier("", "", "", base).send("제목", "본문");
        assertThat(hits).isEmpty();
    }

    @Test
    void 보내기에_실패해도_예외를_던지지_않는다() {
        status = 500;
        new Notifier("", "123:abc", "42", base).send("제목", "본문");
        assertThat(hits).hasSize(1);
    }
}
