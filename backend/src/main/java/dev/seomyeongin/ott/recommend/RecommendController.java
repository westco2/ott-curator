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

    public RecommendController(RecommendService service, dev.seomyeongin.ott.auth.CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(@RequestBody ChatRequest request) {
        if (request == null || request.messages() == null || request.messages().isEmpty()
                || request.messages().stream().anyMatch(m -> m.content() == null || m.content().isBlank())
                || !"user".equals(request.messages().getLast().role())) {
            return ResponseEntity.badRequest().body(Map.of("message", "마지막 메시지는 사용자 메시지여야 합니다"));
        }
        return ResponseEntity.ok(service.chat(request.messages(),
                request.shownIds() == null ? List.of() : request.shownIds().stream().limit(200).toList(),
                currentUser.require()));
    }

    @ExceptionHandler(LlmException.class)
    ResponseEntity<Map<String, String>> llmFailed(LlmException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", "추천 모델이 응답하지 않았습니다. 잠시 후 다시 시도해 주세요."));
    }
}
