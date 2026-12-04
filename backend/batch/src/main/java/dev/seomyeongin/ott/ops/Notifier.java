package dev.seomyeongin.ott.ops;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 파이프라인 결과 · 실패 알림. 알림이 실패해도 배치는 계속한다.
 * - 텔레그램: ott.notify.telegram-token · telegram-chat-id가 있으면 봇으로 보낸다
 * - 아니면 ott.notify-url(ntfy 주제 주소 등)에 본문을 POST
 * - 둘 다 비어 있으면 로그만
 */
@Component
public class Notifier {

    private static final Logger log = LoggerFactory.getLogger(Notifier.class);
    /** 텔레그램 메시지 최대 길이 */
    private static final int TELEGRAM_MAX = 4096;

    private final String url;
    private final String telegramToken;
    private final String telegramChatId;
    private final String telegramApi;
    private final RestClient http = RestClient.create();

    public Notifier(@Value("${ott.notify-url:}") String url,
            @Value("${ott.notify.telegram-token:}") String telegramToken,
            @Value("${ott.notify.telegram-chat-id:}") String telegramChatId,
            @Value("${ott.notify.telegram-api:https://api.telegram.org}") String telegramApi) {
        this.url = trim(url);
        this.telegramToken = trim(telegramToken);
        this.telegramChatId = trim(telegramChatId);
        this.telegramApi = trim(telegramApi);
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    public void send(String title, String body) {
        log.info("[알림] {} — {}", title, body.replace('\n', ' '));
        String text = body.isBlank() ? title : title + "\n" + body;
        try {
            if (!telegramToken.isEmpty() && !telegramChatId.isEmpty()) {
                http.post().uri(telegramApi + "/bot" + telegramToken + "/sendMessage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("chat_id", telegramChatId,
                                "text", text.length() > TELEGRAM_MAX ? text.substring(0, TELEGRAM_MAX - 1) + "…" : text,
                                "disable_web_page_preview", true))
                        .retrieve().toBodilessEntity();
            } else if (!url.isEmpty()) {
                http.post().uri(url)
                        .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                        .body(text)
                        .retrieve().toBodilessEntity();
            }
        } catch (Exception e) {
            // 토큰이 주소에 들어가므로 예외 메시지는 남기지 않는다
            log.warn("알림을 보내지 못했어요: {}", e.getClass().getSimpleName());
        }
    }
}
