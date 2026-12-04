package dev.seomyeongin.ott.ops;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 파이프라인 결과 · 실패 알림. ott.notify-url(ntfy 주제 주소 등)에 본문을 POST한다. 비어 있으면 로그만.
 * 알림이 실패해도 배치는 계속한다.
 */
@Component
public class Notifier {

    private static final Logger log = LoggerFactory.getLogger(Notifier.class);

    private final String url;
    private final RestClient http = RestClient.create();

    public Notifier(@Value("${ott.notify-url:}") String url) {
        this.url = url == null ? "" : url.trim();
    }

    public void send(String title, String body) {
        log.info("[알림] {} — {}", title, body.replace('\n', ' '));
        if (url.isEmpty()) {
            return;
        }
        try {
            http.post().uri(url)
                    .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                    .body(title + "\n" + body)
                    .retrieve().toBodilessEntity();
        } catch (Exception e) {
            log.warn("알림을 보내지 못했어요: {}", e.getMessage());
        }
    }
}
