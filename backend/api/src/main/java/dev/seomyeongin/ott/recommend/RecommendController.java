package dev.seomyeongin.ott.recommend;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.review.LlmException;

/** 채팅 추천: 대화 전체를 보내면 조건 · 답 · 추천 작품을 돌려준다 (서버는 대화를 저장하지 않는다) */
@RestController
@RequestMapping("/api/recommend")
public class RecommendController {

    public record ChatRequest(List<RecommendService.Message> messages, List<Long> shownIds) {
    }

    private final RecommendService service;

    private final dev.seomyeongin.ott.auth.CurrentUser currentUser;
    private final ChatLimiter limiter;

    /** 한 메시지 최대 길이 (입력창도 500자). 모델에는 500자까지만 넣는다 */
    static final int MAX_CONTENT = 2000;
    /** 받는 대화 길이 (모델에는 최근 10개만 넣는다) */
    static final int MAX_MESSAGES = 50;

    public RecommendController(RecommendService service, dev.seomyeongin.ott.auth.CurrentUser currentUser, ChatLimiter limiter) {
        this.service = service;
        this.currentUser = currentUser;
        this.limiter = limiter;
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(@RequestBody ChatRequest request) {
        if (request == null || request.messages() == null || request.messages().isEmpty()
                || request.messages().stream().anyMatch(m -> m.content() == null || m.content().isBlank())
                || !"user".equals(request.messages().getLast().role())) {
            return ResponseEntity.badRequest().body(Map.of("message", "마지막 메시지는 사용자 메시지여야 합니다"));
        }
        if (request.messages().stream().anyMatch(m -> m.content().length() > MAX_CONTENT)) {
            return ResponseEntity.badRequest().body(Map.of("message", "메시지가 너무 길어요. 짧게 나눠서 말해 주세요."));
        }
        long user = currentUser.require();
        java.util.Optional<String> refused = limiter.acquire(user);
        if (refused.isPresent()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("message", refused.get()));
        }
        try {
            List<RecommendService.Message> messages = request.messages();
            return ResponseEntity.ok(service.chat(messages.subList(Math.max(0, messages.size() - MAX_MESSAGES), messages.size()),
                    request.shownIds() == null ? List.of() : request.shownIds().stream().limit(200).toList(), user));
        } finally {
            limiter.release(user);
        }
    }

    @ExceptionHandler(LlmException.class)
    ResponseEntity<Map<String, String>> llmFailed(LlmException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", "추천 모델이 응답하지 않았습니다. 잠시 후 다시 시도해 주세요."));
    }
}
