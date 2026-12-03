# 오늘 뭐 볼까?

OTT(넷플릭스·티빙·웨이브·쿠팡플레이·디즈니+ 등) 작품을 한 곳에서 보고, 평점과 리뷰를 분석해 선호 표시 기반으로 추천하는 개인용 사이트.

> 저장소 · 폴더 · 패키지 이름(`ott-curator`, `ott-curator-api`, `ott-curator-web`)은 예전 이름 그대로 둔다.
> 화면에 보이는 사이트 이름만 "오늘 뭐 볼까?"이다.

- 설계: [docs/DESIGN.md](docs/DESIGN.md)
- 스택: Spring Boot 4.2 (Java 21) + Spring Batch 6 · React 19 + TypeScript (Vite) · PostgreSQL 17 + pgvector

## 구조

```
backend/    Spring Boot API + 수집 배치 (port 8097)
frontend/   Vite React (port 5175, /api는 8097로 프록시)
scripts/    Step 0 검증 스크립트
docker-compose.yml   PostgreSQL + pgvector (port 5435)
```

## 실행

Java 21이 필요하다. 터미널 기본 Java가 17이어도 Gradle이 `backend/gradle.properties`에 지정된 21을 찾아 쓴다.

```bash
docker compose up -d                        # DB

cp .env.example .env                        # 처음 한 번: 값 채우기 (키 이름은 대문자 그대로)

cd backend
set -a; . ../.env; set +a                   # Spring은 .env를 자동으로 읽지 않는다
./gradlew bootRun

cd frontend
npm install && npm run dev                  # http://localhost:5175
```

## 수집 잡 (관리 API, HTTP Basic)

| 잡 | 내용 |
|---|---|
| `tmdbCollectJob` | KR OTT 목록 동기화 → OTT별 작품 목록 → 작품 상세(외부 ID·키워드·출연진·OTT·리뷰) |
| `imdbRatingsJob` | IMDb 평점·에피소드 데이터셋 다운로드 → 우리 작품 평점 반영 → 드라마 에피소드 평점을 시즌별로 집계 (비상업 모드에서만, 약 2분) |
| `netflixTop10Job` | 넷플릭스 공식 국가별 주간 TOP 10(공개 TSV)에서 한국 최근 8주 저장 → 영어 제목을 TMDB 검색으로 작품과 연결 (매주 수요일) |
| `wikidataAwardsJob` | 위키데이터(CC0) SPARQL로 IMDb ID별 수상·후보 기록 수집, 주요 시상식(아카데미·칸·에미·백상 등) 구분 (매주 일요일) |
| `reviewAnalyzeJob` | 리뷰 전처리(언어·짧은 글·중복·작품당 100개) → 로컬 Gemma 분류(5개씩 묶음, 리뷰당 약 3초) → 확신도 0.85 미만은 표시해 두었다가 분류가 끝난 뒤 로컬 Qwen이 한꺼번에 재판정 → 작품별 집계 |
| `titleSummaryJob` | 작품별 AI 한줄평 (Claude Sonnet, 키가 없으면 Gemma 31B). 리뷰가 20% 이상 늘어난 작품만 다시 생성 |
| `normalizeJob` | 태그 사전 동기화 → 제목 정규화·초성 → 공통 장르 → 키워드→태그 → 품질점수 (몇 번 돌려도 결과 같음, 수 초) |

```bash
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/tmdbCollectJob   # 실행 (비동기)
curl -u admin:비밀번호 localhost:8097/api/admin/jobs                           # 최근 실행 상태
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/executions/{id}/restart  # 실패한 실행 이어서
curl -u admin:비밀번호 -X POST 'localhost:8097/api/admin/jobs/reviewAnalyzeJob?limit=100'  # 리뷰 100개만 맛보기
```

TMDB 잡 → IMDb 잡 → 정규화 잡 순서로 실행한다. 매일 자동 실행은 `OTT_SCHEDULE_ENABLED=true`로 켠다 (기본 꺼짐).

## 정규화 (Step 2)

- **공통 장르** 19개: TMDB 영화 장르와 TV 묶음 장르("Action & Adventure" → 액션+모험)를 한 체계로. 매핑은 `V2__normalize.sql`.
- **태그 사전**: `backend/src/main/resources/normalize/tags.tsv` (code · 한글 이름 · 분류 · 동의어). TMDB 키워드를 동의어로 태그에 연결한다.
  사전에 없는 키워드 중 5편 이상에 붙은 것은 `tag_candidate`에 빈도순으로 쌓인다 → 보고 사전에 추가한 뒤 잡을 다시 돌린다.
- **품질점수**(`title_quality`): 소스·영화/드라마별로 투표 수 보정(Bayesian, m=투표 수 중앙값·최소 50) → 백분위 →
  투표 신뢰도로 가중 평균하되 "중간" 가상 의견을 섞어 표가 적은 작품이 과장되지 않게 한다. 장르 안 백분위(`genre_pct`)도 함께 계산.
- **작품 매칭**(`TitleMatcher`·`TitleMatchService`): 외부 소스 작품을 제목 유사도·연도·감독·종류로 점수화, 0.9 이상만 자동 연결하고
  나머지는 `match_queue`로. 왓챠피디아 등 국내 평점 소스를 붙일 때 쓴다.

- **시즌 평점**(`title_season`): TMDB 시즌 평균 점수(투표 수 없음)와 IMDb 에피소드 평점의 시즌 평균(투표 수·평가된 회차 수 포함)을
  나란히 저장한다. 두 소스의 시즌 번호가 다를 수 있다(예: 종이의 집은 IMDb 5시즌, TMDB 3시즌)는 점에 주의.

API: `GET /api/genres`, `GET /api/titles?type&provider&genre&sort=POPULAR|QUALITY&page&size`

## 리뷰 분석 (Step 3)

- **LLM 구성**: 로컬 Ollama `gemma4:26b`가 모든 리뷰를 분류하고, 확신도가 0.85 미만인 리뷰만 다른 계열 모델인
  `qwen3.8:27b`가 묶어서 다시 판정한다 (Step 0 결과: MIXED 여부가 아니라 확신도만 본다. 같은 모델에게 다시 물으면 같은 실수를 반복하기 쉽다).
  두 모델의 판정이 다르면 Qwen 결과를 쓰고 Gemma 판정은 `local_sentiment`에 남긴다. 실측(2026-12-02): Qwen think 끔 리뷰당 약 15초(하나씩),
  think 켬은 리뷰 하나에 15분을 넘겨 쓰지 않는다.
  `ott.llm.escalation=claude`(+ `escalation-model: claude-haiku-5-5`, `ANTHROPIC_API_KEY`)로 바꾸면 Claude가 재판정하고,
  키가 없으면 그 리뷰는 `PENDING`으로 남았다가 키를 넣은 뒤 잡을 다시 돌리면 처리된다. `none`이면 재판정하지 않는다.
- **결과**(`review_analysis`): 긍정·부정·혼합, 점수, 확신도, 모호한 이유, 측면(연기·이야기·연출·영상미·음악·결말), 한국어 핵심 의견,
  스포일러 여부, 모델, 프롬프트 버전. 프롬프트를 바꾸면 `ReviewPrompts.REVIEW_PROMPT_VERSION`을 올린다 → 전부 다시 분석.
- **집계**(`title_review_summary`): 긍정 비율, Wilson 하한, 측면별 호불호, 언어 분포. 리뷰 3개 이상이면 품질점수에 20% 반영.
- **한줄평**: 한줄평·장점 3·단점 2·추천/비추천 대상·여론 요약. 리뷰 원문 대신 분석 결과(핵심 의견)만 넣어 원문 인용을 막는다.
  리뷰가 10개 미만이면 "리뷰 부족"으로 표시하고 줄거리·장르·태그 위주로 만든다. 한 번에 200편까지(비용 제한).

## 테스트

```bash
cd backend && ./gradlew test      # Docker 필요 (Testcontainers로 pgvector Postgres를 띄움)
cd frontend && npm run build      # 타입 체크 + 빌드
```

## Step 0 — 검증 스크립트

```bash
TMDB_API_KEY=xxxx node scripts/step0/check-tmdb.mjs       # KR OTT 목록, 작품 수, 리뷰 수, IMDb 연결률
node scripts/step0/test-gemma.mjs gemma4:26b                # 로컬 Gemma 4 리뷰 분류 정확도와 속도
```

`scripts/step0/reviews-sample.json`은 테스트용으로 직접 작성한 예시 리뷰다. 실제 실험에서는 실제 리뷰에 라벨을 붙여 교체한다.
