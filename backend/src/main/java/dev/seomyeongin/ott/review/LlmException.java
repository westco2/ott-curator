package dev.seomyeongin.ott.review;

/** LLM 호출 실패 또는 응답이 형식에 맞지 않음. 배치에서는 건너뛰기(skip) 대상이다. */
public class LlmException extends RuntimeException {

    public LlmException(String message) {
        super(message);
    }

    public LlmException(String message, Throwable cause) {
        super(message, cause);
    }
}
