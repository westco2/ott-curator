package dev.seomyeongin.ott.review;

public interface StructuredLlm {

    <T> T generate(LlmRequest<T> request);

    /** 지금 호출할 수 있는지 (Claude는 API 키가 있어야 한다) */
    boolean available();

    String name();
}
