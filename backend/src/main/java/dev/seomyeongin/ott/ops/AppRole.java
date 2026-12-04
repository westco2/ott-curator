package dev.seomyeongin.ott.ops;

/**
 * 서버 역할 (ott.role). 같은 jar를 역할만 바꿔 두 번 띄운다.
 * <ul>
 *   <li>ALL: 화면 · API와 배치를 한 서버에서 (개발 · 테스트). 관리 API가 잡을 바로 실행한다</li>
 *   <li>WEB: 화면 · API만. 잡 실행 요청은 job_request에 넣고 작업 서버를 깨운다 → 배치가 돌아도 언제든 다시 배포할 수 있다</li>
 *   <li>WORKER: 배치만. 새벽 파이프라인과 쌓인 요청을 처리하고, 할 일이 없으면 스스로 꺼진다</li>
 * </ul>
 */
public enum AppRole {
    ALL, WEB, WORKER;

    public static AppRole of(String value) {
        return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }
}
