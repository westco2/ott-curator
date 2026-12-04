rootProject.name = "ott-curator"

// core: 두 서버가 같이 쓰는 것 (엔티티 · 설정 · TMDB/LLM/임베딩 클라이언트 · 잡 요청 큐 · DB 마이그레이션)
// api: 웹 서버 (화면 · API · 사용자 데이터). 배치 코드가 없다
// batch: 작업 서버 (수집 · 정리 · 리뷰 분석 · 한줄평 · 임베딩 · 새벽 파이프라인). 웹 서버가 없다
include("core", "api", "batch")
