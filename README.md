# 오늘 뭐 볼까?

[![CI](https://github.com/westco2/ott-curator/actions/workflows/ci.yml/badge.svg)](https://github.com/westco2/ott-curator/actions/workflows/ci.yml)

국내 OTT 8곳(넷플릭스 · 티빙 · 웨이브 · 쿠팡플레이 · 디즈니+ 등)의 작품 **3.5만 편**을 한 곳에서 찾고,
사용자 리뷰 **1.7만 개**를 로컬 LLM으로 분석한 여론과 내 좋아요를 바탕으로 "오늘 볼 작품"을 골라 주는 개인용 사이트.

맥미니 한 대에서 수집 배치 · API · LLM · DB를 모두 돌리고, 가족은 Tailscale로 휴대폰 홈 화면 앱(PWA)처럼 쓴다.

![홈](docs/screenshots/home.png)

## 주요 기능

- **홈**: 넷플릭스 공식 한국 주간 TOP 10, 미국 TOP 10(한국에서 볼 수 있는 작품만), 새로 나온 · OTT에 새로 들어온 작품, 그 시기의 계절 · 기념일 줄(크리스마스 · 겨울 · 빼빼로데이 · 설 · 추석 · 수능 · 핼러윈 등), 그리고 "숨은 명작" · "주말 하루 정주행" · "혼자 몰입해서 보기" 같은 주제 줄이 매일 바뀐다.
- **둘러보기 · 검색**: OTT · 장르 · 종류 필터와 인기 / 평점 / 최신 정렬. 띄어쓰기 · 원제 · 영어 제목(`parasite`) · 초성(`ㄱㅅㅊ` → 기생충)으로 찾는다.
- **작품 상세**: TMDB · IMDb 평점과 투표 수로 보정한 순위("드라마 중 상위 12%"), 드라마 시즌별 평점 차트, 수상 기록,
  **리뷰 여론**(호평 비율 · 연기 / 이야기 / 연출 등 측면별 호불호 · AI 한줄평 · 이런 분께 추천).
- **취향 추천**: 좋아요 · 봤어요 · 관심 없음 표시만으로 "나를 위한 추천", "‘○○’ 좋아하셨다면", "다시 볼까요?" 줄을 만든다.
  채팅으로 조건을 말하면 골라 주고("넷플릭스에 있는 무섭지 않은 미스터리"), 뜻으로도 찾는다("비 오는 날 보기 좋은 잔잔한 영화").
- **제작 · 출연 · 사람**: 작품의 전체 출연 · 제작진을 모달로 보고, 사람을 누르면 그 사람 작품 중 국내 OTT에서 볼 수 있는 것만 모아 본다.
- **모바일 앱처럼**: 홈 화면에 추가(PWA), 아래 탭, 뒤로 가기 하면 보던 스크롤 · 가로 줄 위치 그대로.
- **사람마다 따로**: 가족 계정(초대 코드 가입)마다 표시 · 구독 OTT · 추천이 따로. 포트폴리오 방문자용 체험 계정.

| 둘러보기 | 작품 상세 |
|---|---|
| ![둘러보기](docs/screenshots/browse.png) | ![상세](docs/screenshots/detail.png) |
| **리뷰 여론** (TMDB 사용자 리뷰 AI 분석) | **제작 · 출연 전체 보기** |
| ![리뷰 여론](docs/screenshots/detail-reviews.png) | ![제작 · 출연](docs/screenshots/credits.png) |

**사람별 작품**: 그 사람이 나온 작품 중 국내 OTT에서 볼 수 있는 것만, 배역과 함께

![사람](docs/screenshots/person.png)

**모바일**: 홈 · 작품 상세 · 사람별 작품

<p align="center">
  <img src="docs/screenshots/mobile-home.png" width="250" alt="모바일 홈">
  <img src="docs/screenshots/mobile-detail.png" width="250" alt="모바일 상세">
  <img src="docs/screenshots/mobile-person.png" width="250" alt="모바일 사람별 작품">
</p>

**계절 · 기념일 줄**: 그 시기에만 홈에 나온다 (12월엔 크리스마스 · 겨울, 11월엔 빼빼로데이 · 수능, 명절엔 가족과 함께)

![크리스마스 줄](docs/screenshots/seasonal.png)

**미국 넷플릭스 TOP 10**: 한국에서 볼 수 없는 작품은 순위 자리를 지키며 이유를 적은 카드로

![미국 넷플릭스 TOP 10](docs/screenshots/top10-us.png)

## 아키텍처

서버는 두 개다. **웹 서버**는 늘 켜져 사용자 요청을 받고, **작업 서버**는 새벽에만 켜져 데이터를 모으고 AI로 다듬은 뒤 스스로 꺼진다.
둘은 서로 직접 부르지 않고 **DB로만 대화**한다(잡 요청 큐 · Postgres NOTIFY).

```mermaid
flowchart TB
  USER(["가족 · 방문자<br/>휴대폰(PWA) · PC 브라우저"])
  SRC["외부 데이터<br/>TMDB · IMDb · 넷플릭스 TOP 10 · 위키데이터"]

  subgraph MAC["맥미니 한 대 · launchd로 상시 운영"]
    direction TB
    API["<b>웹 서버</b> api.jar · 늘 켜져 있음<br/>React 화면 · 검색 · 추천 · 로그인 · 내 목록"]
    BATCH["<b>작업 서버</b> batch.jar · 필요할 때만 켜짐<br/>새벽 파이프라인 · 일이 끝나면 스스로 꺼짐"]
    DB[("<b>PostgreSQL 17</b><br/>작품 · 평점 · 리뷰 분석 · 태그<br/>임베딩(pgvector) · 사용자 데이터")]
    LLM["<b>Ollama 로컬 LLM</b><br/>Gemma 4 · Qwen · bge-m3"]
  end

  CLAUDE["Claude API (선택)<br/>한줄평"]

  USER == "HTTPS · Tailscale" ==> API
  API <--> DB
  API -- "채팅 추천 · 뜻으로 찾기" --> LLM
  SRC -- "매일 새벽 4시 수집" --> BATCH
  BATCH -- "적재" --> DB
  BATCH -- "리뷰 분류 · 태깅 · 임베딩" --> LLM
  BATCH -.-> CLAUDE
  API -. "① 잡 요청 (DB 큐 job_request)" .-> BATCH
  BATCH -. "② 홈 갱신 알림 (NOTIFY)" .-> API
```

**새벽 파이프라인** (작업 서버, 앞 잡이 끝나야 다음 잡. 끊겨도 이어서 돈다)

```mermaid
flowchart LR
  subgraph COLLECT["1 · 모으기"]
    direction TB
    T["TMDB<br/>작품 · OTT · 리뷰 · 출연진"] --> I["IMDb<br/>평점 · 시즌별 평점"]
  end
  subgraph CLEAN["2 · 다듬기"]
    direction TB
    N["정리<br/>장르 · 키워드→태그 · 품질점수"] --> F["넷플릭스 TOP 10<br/>영어 제목 → 작품 연결"]
  end
  subgraph AI["3 · AI로 이해하기 (로컬 LLM, 비용 0)"]
    direction TB
    R["리뷰 분석<br/>Gemma 분류 → Qwen 재판정"] --> S["AI 한줄평"] --> G["LLM 태깅<br/>분위기 · 시기 · 누구와"] --> E["임베딩<br/>bge-m3"]
  end
  DONE(["홈 갱신 · 텔레그램 알림"])
  COLLECT --> CLEAN --> AI --> DONE
```

| 영역 | 사용 기술 |
|---|---|
| 백엔드 | Java 21 · Spring Boot 4.2 · Spring Batch 6 · Spring Security (세션 + 로그인 유지 + CSRF) · JdbcClient · Flyway |
| DB | PostgreSQL 17 · pgvector(임베딩 근접 검색) · pg_trgm(제목 유사도 검색) |
| AI | Ollama(Gemma 4 26B 리뷰 분류 · Qwen 재판정 · bge-m3 임베딩) · Claude API(선택) |
| 프런트엔드 | React 19 · TypeScript · Vite · TanStack Query · React Router |
| 테스트 · 운영 | JUnit + Testcontainers(실제 Postgres) · Playwright(PC · 모바일) · GitHub Actions · launchd · Tailscale |

## 기술적으로 고민한 것

- **평점을 믿을 수 있게**: 투표 2개로 10점인 작품이 위로 오는 문제. 소스 · 영화/드라마별로 투표 수 보정(Bayesian) → 백분위 →
  투표 신뢰도로 가중 평균해 "같은 종류 중 상위 N%"로 보여 주고, 투표 10개 미만 점수는 화면에서 숨긴다.
- **리뷰 1.7만 개를 API 비용 없이**: 로컬 Gemma가 5개씩 묶어 분류하고, 확신도 0.85 미만만 **다른 계열 모델(Qwen)이 몰아서 재판정**한다
  (같은 모델에게 다시 물으면 같은 실수를 되풀이하기 쉬워서). 재판정 리뷰 71개에 직접 정답을 붙여 보니 재판정이 정확도를 올렸지만
  (추정 77% → 82%), Qwen이 가벼운 단점이 붙은 호평을 "혼합"으로 깎는 버릇이 있어 그 경우만 Gemma 판정을 둔다(→ 약 86%).
  재판정 모델은 같은 표본으로 비교해 고른다(2026-12-29, 70개 중 맞힌 수: Qwen 3.8 47개 → Qwen 4 56개).
  또 4개 중 1개꼴인 줄거리 소개 · 홍보 링크 같은 **의견 없는 글은 "의견 없음"으로 분류해 집계에서 뺀다**.
  한줄평에는 리뷰 원문 대신 분석 결과만 넣어 원문 인용을 막는다.
  긴 배치는 Spring Batch로 끊겨도 이어서 돌릴 수 있게 했다.
- **추천 이유가 보이게**: 좋아요한 작품마다 임베딩이 가까운 작품을 모아 관련도 · 취향 · 품질 · 신선도로 점수를 매기고,
  관심 없음과 아주 비슷하면 감점, MMR로 비슷한 작품이 몰리지 않게 한다. 카드마다 "‘기생충’ · 블랙코미디" 같은 이유를 단다.
- **한국어 검색**: 띄어쓰기를 무시한 정규화 제목 · 원제 · 영어 제목 · 초성을 pg_trgm으로 함께 찾고, 정확히 같은 제목을 먼저 보여 준다.
- **넷플릭스식 홈의 디테일**: 줄 수십 개를 이어서 불러오면서도 뒤로 가기 하면 스크롤과 줄마다 가로 위치를 되살린다
  (history 항목별로 기억, `content-visibility` 높이를 기억해 모바일에서 위치가 밀리지 않게).
- **테스트**: 실제 Postgres(pgvector · pg_trgm)를 Testcontainers로 띄운 백엔드 테스트 120개, 가짜 API로 도는 Playwright e2e를 PC · 모바일로.
  푸시마다 GitHub Actions에서 모두 돈다.

## 지금 규모 (2026-12)

작품 35,224편 · OTT 8곳 · 리뷰 17,057개 중 16,938개 분석 · AI 한줄평 446편 · 수상 기록 12,007건 · 임베딩 35,224개 · 태그 156종(LLM 태깅으로 채우는 중)

아래는 개발 · 운영 문서.

---

## 구조

```
backend/            Spring Boot 멀티모듈 (Gradle)
  core/             두 서버가 같이 쓰는 것: 엔티티 · 설정 · TMDB/LLM/임베딩 클라이언트 · 잡 요청 큐 · DB 마이그레이션
  api/              웹 서버 (api.jar, port 8097): 화면 · API · 로그인 · 사용자 데이터 · 추천. 배치 코드가 없다
  batch/            작업 서버 (batch.jar, 포트 없음): 수집 · 정리 · 리뷰 분석 · 한줄평 · 임베딩 · 새벽 파이프라인
frontend/           Vite React (개발 5175, /api는 8097로 프록시) · e2e/ Playwright
scripts/macos/      상시 운영 설치 · 실행 스크립트 (웹 서버 run.sh · 작업 서버 run-worker.sh)
scripts/step0/      Step 0 검증 스크립트
.github/workflows/  CI
docker-compose.yml  PostgreSQL + pgvector (port 5435)
```

> 저장소 · 폴더 · 패키지 이름(`ott-curator`, `ott-curator-api`, `ott-curator-web`)은 예전 이름 그대로 둔다.
> 화면에 보이는 사이트 이름만 "오늘 뭐 볼까?"이다.

## 실행

Java 21이 필요하다. 터미널 기본 Java가 17이어도 Gradle이 `backend/gradle.properties`에 지정된 21을 찾아 쓴다.

```bash
docker compose up -d                        # DB

cp .env.example .env                        # 처음 한 번: 값 채우기 (키 이름은 대문자 그대로)

cd backend
set -a; . ../.env; set +a                   # Spring은 .env를 자동으로 읽지 않는다
./gradlew :api:bootRun                      # 웹 서버 (8097)
OTT_WORKER_IDLE_EXIT=0 ./gradlew :batch:bootRun   # 작업 서버 (잡을 돌릴 때만, 다른 터미널). 0: 쉬어도 꺼지지 않음

cd frontend
npm install && npm run dev                  # http://localhost:5175
```

## 상시 운영 (맥미니)

```bash
./scripts/macos/install-service.sh        # 전체: 웹 서버 다시 시작 + 작업 서버 등록 (다시 실행해도 됨)
./scripts/macos/install-service.sh web    # 웹 서버만 (배치는 계속 돈다)
./scripts/macos/install-service.sh ui     # 화면만 바꿔 끼움 (서버를 다시 켜지 않는다)
./scripts/macos/uninstall-service.sh      # 되돌리기
```

모듈을 나눠 jar 두 개로 띄운다: 작품 데이터를 만드는 작업 서버(`batch`)와 사용자에게 서비스하는 웹 서버(`api`).
웹 서버 jar에는 배치 코드(Spring Batch · Claude SDK · 수집기)가 없고, 작업 서버 jar에는 웹 서버(Tomcat · Security)가 없다.
둘은 같은 Postgres를 쓰고, 서로는 DB로만 연락한다(잡 요청 큐 · NOTIFY). 긴 배치(리뷰 재분석은 몇 시간)가 돌아도 화면 · API는 언제든 다시 배포할 수 있다.

| | 웹 서버 (`api.jar`) | 작업 서버 (`batch.jar`) |
|---|---|---|
| 하는 일 | 화면 · API · 로그인 · 사용자 데이터 · 추천 채팅 | 수집 · 정리 · 리뷰 분석 · 한줄평 · 임베딩: 새벽 파이프라인 · 관리 API로 요청한 잡 |
| 주소 | `127.0.0.1:8097` (tailscale serve로 바깥에) | 없음 (웹 서버 없이 뜬다) |
| launchd | `dev.seomyeongin.ott-curator`, 항상 켜짐 | `…-worker`, 새벽 4시 · 로그인할 때 · 잡 요청이 오면 켜지고 할 일이 없으면 2분 뒤 꺼짐 |
| 다시 시작 | 언제든 | 배치가 쉴 때만 (배포 스크립트가 일하는 중이면 건드리지 않는다) |

- **새벽 파이프라인**(`NightlyPipeline`): DB 백업 → 수집 → IMDb → 정리 → 넷플릭스 → 리뷰 분석 → 한줄평 → LLM 태깅 → 임베딩(일요일엔 수상 기록을 맨 앞에)을
  앞 잡이 끝나야 다음 순서로. 하나가 실패해도 나머지는 돈다. 하루 한 번 04:00 이후 → 그 시각에 맥미니가 꺼져 있었으면 켜질 때 따라잡고,
  중간에 꺼지면 끝낸 잡은 건너뛰고 이어서(`pipeline_run`). 같은 잡이 이미 돌고 있으면(예: 관리 API로 시작한 긴 재분석) 끝나길 기다린다.
- **백업**: 파이프라인이 데이터를 바꾸기 전에 `scripts/macos/backup-db.sh`가 DB 전체를 `~/Backups/ott-curator`에 저장한다(약 230MB · 20초).
  끝까지 읽히는지 확인한 것만 남기고, 최근 7일 + 일요일 4주치를 보관한다. 다른 곳에 두려면 `.env`의 `OTT_BACKUP_DIR`.
  가족이 좋아요 · 봤어요 · 관심 없음을 남긴 작품은 TMDB에서 사라져도 지우지 않는다.

  ```bash
  ./scripts/macos/backup-db.sh 이름          # 지금 백업 (이름을 붙이면 자동으로 지우지 않는다)
  ./scripts/macos/restore-db.sh             # 백업 목록
  ./scripts/macos/restore-db.sh --check     # 가장 최근 백업을 임시 DB에 되돌려 개수를 비교하고 지운다
  ./scripts/macos/restore-db.sh <파일>       # 되돌리기 (지금 DB는 이름을 바꿔 남겨 둔다)
  ```
- **잡 요청**: 웹 서버의 관리 API는 잡을 직접 돌리지 않고 `job_request`에 넣은 뒤 작업 서버를 깨운다(`launchctl kickstart`).
  작업 서버는 하나씩 끝까지 실행한다 → 긴 잡과 파이프라인이 겹치지 않는다.
- **서버끼리 알리기는 Postgres로**: 배치가 홈에 보일 데이터를 바꾸면 `NOTIFY home_changed` → 웹 서버가 `LISTEN`하다가 홈 캐시를 비운다.
  잡을 실행하는 서버는 advisory lock으로 하나만. 작업 서버가 뜰 때 지난번에 끊긴 실행(STARTED로 남은 것)을 FAILED로 정리 → `restart`로 이어서.
  웹 서버 1대 · 사용자 몇 명이라 Redis 없이 Postgres 하나로 충분하다 (웹 서버를 여러 대로 늘리면 세션 · 캐시 공유용으로 검토).
- **알림**: `.env`에 텔레그램 봇(`OTT_TELEGRAM_BOT_TOKEN` · `OTT_TELEGRAM_CHAT_ID`)을 넣으면 파이프라인 결과 · 실패를 봇으로 보낸다.
  실패는 아니지만 두면 안 되는 것(건너뛴 항목 · 밀린 재판정)은 제목에 "확인할 것 N"으로 붙는다.
  없으면 `OTT_NOTIFY_URL`(예: ntfy 주제 주소)로, 둘 다 비어 있으면 로그만.
- **DB 마이그레이션은 추가만**: 웹 서버만 새로 배포할 때 작업 서버는 예전 코드로 돌 수 있다. 컬럼 삭제 · 이름 변경은 배치가 쉴 때 배포
  (작업 서버가 일하는 중에 새 마이그레이션이 있으면 배포 스크립트가 멈춘다, `--force`로 무시).
- 웹 서버는 launchd(로그인하면 자동 시작 · 죽으면 다시 시작)로 `127.0.0.1:8097`에 띄우고, 화면 빌드도 같은 주소에서 제공한다(`OTT_WEB_DIST`).
- 빌드한 jar와 화면은 `~/Library/Application Support/ott-curator`로 복사해서 돌린다 → 개발 중 다시 빌드해도 운영 화면은 그대로.
- 바깥 주소는 `tailscale serve` → Tailscale에 로그인한 기기에서 `https://mini-macmini.tail3e34a3.ts.net`(HTTPS, Tailscale이 인증서 자동 발급 · 갱신)
  또는 `http://mini-macmini:8097`. 서버 자체는 127.0.0.1에만 열린다. 안드로이드 Chrome은 HTTPS 주소에서만 앱으로 설치된다.
- `.env`는 서버가 뜰 때 `scripts/macos/run.sh` · `run-worker.sh`가 읽는다 (plist에 비밀 값을 넣지 않음). 상시 운영에서는 새벽 파이프라인이 기본으로 켜진다
  (`.env`의 `OTT_SCHEDULE_ENABLED`는 개발용, 상시 운영에서 끄려면 `OTT_SERVICE_SCHEDULE_ENABLED=false`).
- DB 컨테이너는 `restart: unless-stopped` → Docker가 뜨면 함께 뜬다.
- 로그: `~/Library/Logs/ott-curator/api.log`(웹) · `batch.log`(작업). 웹 서버 다시 시작: `launchctl kickstart -k gui/$(id -u)/dev.seomyeongin.ott-curator`
- 개발할 때는 운영 서버와 포트가 겹치므로 `:api:bootRun` 전에 `launchctl bootout gui/$(id -u)/dev.seomyeongin.ott-curator`.
  개발용 작업 서버(`:batch:bootRun`)는 운영 작업 서버와 같은 advisory lock을 쓰므로 둘 중 하나만 잡을 돌린다.

## 수집 잡 (관리 API, HTTP Basic)

| 잡 | 내용 |
|---|---|
| `tmdbCollectJob` | KR OTT 목록 동기화 → OTT별 작품 목록 → 작품 상세(외부 ID·키워드·출연진·OTT·영어 제목·리뷰) |
| `imdbRatingsJob` | IMDb 평점·에피소드 데이터셋 다운로드 → 우리 작품 평점 반영 → 드라마 에피소드 평점을 시즌별로 집계 (비상업 모드에서만, 약 2분) |
| `netflixTop10Job` | 넷플릭스 공식 국가별 주간 TOP 10(공개 TSV)에서 한국 · 미국 최근 8주 저장 → 영어 제목을 TMDB 검색(3페이지까지)으로 작품과 연결 — 영어 제목 · 원제 · 나라별 제목 중 하나가 정확히 같은 작품만, 여럿이면 순위에 오른 때와 공개일이 가까운 것. 못 찾은 제목은 이유를 남기고(홈에 빈 카드) 다음 날 다시. 틀린 연결은 `PUT /api/admin/netflix-titles`로 직접 고친다 (매일 07:00, 순위는 화요일에 바뀜) |
| `wikidataAwardsJob` | 위키데이터(CC0) SPARQL로 IMDb ID별 수상·후보 기록 수집, 주요 시상식(아카데미·칸·에미·백상 등) 구분 (매주 일요일) |
| `reviewAnalyzeJob` | 리뷰 전처리(언어·짧은 글·중복·작품당 100개) → 로컬 Gemma 분류(5개씩 묶음, 리뷰당 약 3초) → 확신도 0.85 미만은 표시해 두었다가 분류가 끝난 뒤 로컬 Qwen이 한꺼번에 재판정(Gemma 긍정 → Qwen 혼합이면 Gemma 판정 유지) → 작품별 집계 (의견 없음은 제외) |
| `titleSummaryJob` | 작품별 AI 한줄평 (Claude Sonnet, 키가 없으면 Gemma 31B). 리뷰가 20% 이상 늘어난 작품만 다시 생성 |
| `titleTagJob` | LLM 태깅 (로컬 Gemma, 작품당 약 2~3초): 줄거리·장르·TMDB 키워드·리뷰 요약을 보고 태그 사전의 code 중에서만 고른다. 확신도 0.6 이상만 `title_tag(source='LLM')`에, TMDB 키워드로 이미 붙은 태그는 빼고. 입력이 같으면 묻지 않고 넘어간다(`title_tag_run`). OTT에 있는 작품만, 처음 붙이는 작품 → 한국 작품 → 태그 적은 작품 → 인기순으로 새로 묻는 수만 한 번에 2,000편. 끝나면 작품 정보와 어긋나는 태그를 지운다(`TagRules`) |
| `titleEmbedJob` | 작품 임베딩 (로컬 Ollama `bge-m3`, 1024차원): 장르·태그·키워드·감독·출연·줄거리·한줄평으로 글을 만들어 임베딩. 글이 그대로면 건너뜀. 처음 한 번 약 20분 (3.5만 편) |
| `normalizeJob` | 태그 사전 동기화 → 제목 정규화·초성 → 공통 장르 → 키워드→태그 → 어긋나는 태그 지우기 → 품질점수 (몇 번 돌려도 결과 같음, 수 초) |

```bash
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/tmdbCollectJob   # 실행 (비동기)
curl -u admin:비밀번호 localhost:8097/api/admin/jobs                           # 최근 실행 상태
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/executions/{id}/restart  # 실패한 실행 이어서
curl -u admin:비밀번호 -X POST 'localhost:8097/api/admin/jobs/reviewAnalyzeJob?limit=100'  # 리뷰 100개만 맛보기
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/pipeline        # 오늘 새벽 파이프라인 처음부터 다시
curl -u admin:비밀번호 localhost:8097/api/admin/jobs/pipeline                 # 최근 파이프라인 (끝낸 잡 · 실패한 잡)
curl -u admin:비밀번호 localhost:8097/api/admin/jobs/requests                 # 잡 요청 (대기 · 실행 결과)
```

웹 서버는 잡을 직접 실행하지 않는다: 실행 · 재시작 요청을 큐(`job_request`)에 넣고(응답: 요청 id · 아직 꺼내지 않음) 작업 서버를 깨우면,
작업 서버가 꺼내 실행한다. 실행 기록은 웹 서버가 Spring Batch 테이블(`batch_*`, Flyway가 만든다)을 직접 읽어 보여 준다.
매일 자동 실행(새벽 파이프라인)은 작업 서버에서 `OTT_SCHEDULE_ENABLED=true`일 때 (개발 기본 꺼짐, 상시 운영은 켜짐).

## 정규화 (Step 2)

- **공통 장르** 19개: TMDB 영화 장르와 TV 묶음 장르("Action & Adventure" → 액션+모험)를 한 체계로. 매핑은 `V2__normalize.sql`.
- **태그 사전**: `backend/batch/src/main/resources/normalize/tags.tsv` (code · 한글 이름 · 분류 · 동의어). TMDB 키워드를 동의어로 태그에 연결한다.
  분류는 원작 · 형식 · 소재 · 배경 · 분위기 · 기타에 더해 **시기 · 기념일**(크리스마스 · 겨울 · 여름 · 핼러윈 · 밸런타인 · 명절 · 시험 등, 홈 계절 줄),
  **누구와 볼까**(혼자 · 연인 · 가족 · 친구), **주의**(수위 높은 폭력 · 성적 장면 · 동물 학대: 화면에 보이지 않고 가족 · 계절 줄에서 빼는 데만).
  TMDB 키워드가 거의 없는 한국 작품과 분위기 · 누구와 볼까 태그는 `titleTagJob`(LLM)이 같은 사전 안에서 채운다.
  사전을 크게 바꿔 전체를 다시 태깅하려면 `title_tag_run`을 비운다.
- **태그 규칙**(`TagRules`): 종류 · 장르 · 회차 · 제작 국가와 어긋나는 태그를 지운다. LLM은 꼭 맞는 말이 없으면 가까운 태그로 채우고
  (사랑 이야기면 모두 "로맨틱 코미디", 짧은 영화도 "미니시리즈"), TMDB 키워드는 소재를 형식으로 읽게 한다(competition → "예능").
  처음 돌렸을 때 29만 개 중 1만 4천 개가 빠졌다. 모르는 값이면 지우지 않는다.
- **볼 수 있는 곳**(`title_ott`): 카드 로고 · OTT 필터 · 구독 기준 추천은 구독료 안에서 볼 수 있는 것(구독 · 무료 · 광고형)만 본다.
  대여 · 구매는 상세 화면에 따로 보여 준다.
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
  `qwen4:35b-a3b`가 묶어서 다시 판정한다 (Step 0 결과: MIXED 여부가 아니라 확신도만 본다. 같은 모델에게 다시 물으면 같은 실수를 반복하기 쉽다).
  두 모델의 판정이 다르면 Qwen 결과를 쓰고 Gemma 판정은 `local_sentiment`에 남긴다. 단, Gemma 긍정 → Qwen 혼합이면 Gemma 판정을 둔다
  (2026-12-04 직접 채점한 표본에서 이 경우만 Gemma가 14건 중 11건 맞음). 줄거리 소개 · 홍보 · 가사처럼 평가가 없는 글은 `NONE`(의견 없음)으로 받아 집계 · 한줄평 입력에서 뺀다. 실측(2026-12-29, 다섯 개씩 · think 끔): Qwen 4 리뷰당 2.5초, Qwen 3.8 4.9초.
  Qwen은 가끔 한자 낱말을 섞어 써서 그런 핵심 의견은 버린다. 모델이 없거나 실패한 리뷰는 `PENDING`으로 남고, 남은 수와 이유가 새벽 알림에 나온다.
  `ott.llm.escalation=claude`(+ `escalation-model: claude-haiku-5-5`, `ANTHROPIC_API_KEY`)로 바꾸면 Claude가 재판정하고,
  키가 없으면 그 리뷰는 `PENDING`으로 남았다가 키를 넣은 뒤 잡을 다시 돌리면 처리된다. `none`이면 재판정하지 않는다.
- **결과**(`review_analysis`): 긍정·부정·혼합, 점수, 확신도, 모호한 이유, 측면(연기·이야기·연출·영상미·음악·결말), 한국어 핵심 의견,
  스포일러 여부, 모델, 프롬프트 버전. 프롬프트를 바꾸면 `ReviewPrompts.REVIEW_PROMPT_VERSION`을 올린다 → 전부 다시 분석.
- **집계**(`title_review_summary`): 긍정 비율, Wilson 하한, 측면별 호불호, 언어 분포. 리뷰 3개 이상이면 품질점수에 20% 반영.
- **한줄평**: 한줄평·장점 3·단점 2·추천/비추천 대상·여론 요약. 리뷰 원문 대신 분석 결과(핵심 의견)만 넣어 원문 인용을 막는다.
  리뷰가 10개 미만이면 "리뷰 부족"으로 표시하고 줄거리·장르·태그 위주로 만든다. 한 번에 200편까지(비용 제한).

## 가족 계정 (로그인)

- 작품 조회 · 검색 · 둘러보기는 누구나, 표시(좋아요 · 봤어요 · 관심 없음) · 추천 · 내 목록은 로그인해야 한다. 모든 표시와 구독 OTT는 사람마다 따로.
- **주인 계정**: 첫 계정(id 1)에 지금까지의 표시가 들어 있다. `.env`의 `OTT_OWNER_USERNAME` · `OTT_OWNER_PASSWORD` · `OTT_OWNER_NAME`으로 정하고,
  비밀번호가 없으면 서버가 처음 뜰 때 임시 비밀번호를 로그에 한 번 출력한다 → 로그인 후 내 목록 > 계정에서 바꾼다.
- **가족 가입**: `.env`에 `OTT_INVITE_CODE`를 넣으면 `/signup`에서 그 코드로 가입할 수 있다 (비어 있으면 가입 불가).
- 세션 로그인(Spring Security 폼 로그인) + "로그인 상태 유지" 90일(DB 토큰 `persistent_logins`, 쓸 때마다 바뀌고 재사용되면 막힘),
  비밀번호 BCrypt, 쿠키 세션이라 CSRF 방어(프런트가 `XSRF-TOKEN` 쿠키를 `X-XSRF-TOKEN` 헤더로).
- 관리 API(`/api/admin/**`)는 그대로 관리자 Basic 인증 (가족 계정으로는 403).

- **체험 계정**(포트폴리오 방문자용): `OTT_DEMO_ENABLED=true`면 로그인 화면에 "체험 계정으로 둘러보기" 버튼이 생긴다.
  비밀번호 없이 세션만 만들고(로그인 유지 쿠키 없음), 좋아요 5편이 미리 들어 있어 추천을 바로 볼 수 있다.
  매일 04:30과 서버 시작 때 처음 상태로 되돌리며, 비밀번호 로그인 · 변경은 막는다.

API: `GET /api/auth/me`, `POST /api/auth/login`(폼: username · password · remember-me), `POST /api/auth/logout`,
`POST /api/auth/signup`, `PUT /api/auth/password`

## 개인 기능 · 추천 (Step 5) · 뜻으로 찾기 (Step 4.5)

Ollama에 임베딩 모델이 필요하다: `ollama pull bge-m3`

- **표시**: 좋아요 / 관심 없음(`user_reaction`, 둘 중 하나) + 봤어요(`user_watched`, 따로) 세 가지뿐이다.
  "보고 싶어요"는 따로 저장하지 않고 조합으로 보여 준다: 좋아요 + 안 봄 = 보고 싶어요, 좋아요 + 봤어요 = 다시 볼까요?
  (예전 `user_watchlist`는 V10에서 좋아요로 합쳤다.) 상세 화면 버튼, PC에서는 카드에 마우스를 올려도 누를 수 있다.
- **봤어요**: 새로 고르는 추천(나를 위한 추천 · 채팅 추천)에서 빠진다. 다시 볼 작품은 "다시 볼까요?" 줄에만.
- **관심 없음**: 추천(나를 위한 추천 · 채팅 추천 · 뜻으로 찾기)에서만 빠지고, 홈 · 둘러보기 · 비슷한 작품 같은 목록에서는 흑백으로 흐리게 보인다.
- **구독 OTT**(`user_subscription`): 고르면 나를 위한 추천 · 채팅 추천(OTT를 말하지 않았을 때) · 뜻으로 찾기가 그 OTT 작품만. 비어 있으면 전체.
- **나를 위한 추천**(`TasteRecommender`): 좋아요 3편 이상부터. 좋아요한 작품마다 임베딩이 가까운 작품을 모으고(최근 좋아요일수록 가중치 큼),
  `0.55·관련도 + 0.2·취향 프로필 유사도 + 0.15·품질 + 0.1·신선도 − 관심 없음과 아주 비슷하면 감점` → MMR로 다양하게.
  이유는 가장 가까운 좋아요 작품 + 함께 가진 태그. 이미 표시한 작품(봤어요 포함)은 뺀다.
- **홈 개인 줄**: 보고 싶어요(좋아요했지만 안 본 작품) · 나를 위한 추천 · ‘○○’ 좋아하셨다면(매일 다른 좋아요 작품 2개) · 다시 볼까요?(봤고 좋아요한 작품).
  좋아요가 3편보다 적으면 "좋아하는 작품 고르기" 카드.
- **뜻으로 찾기**(`SemanticSearch`): 검색어 임베딩과 가까운 300편 + 규칙으로 뽑은 조건(종류 · 나라 · 장르 · 태그 · 사람 이름 · 작품 제목) 보너스.
  "기생충 같은 영화"처럼 제목이 있으면 그 작품 임베딩을 반 섞는다. 임베딩할 글에는 제목을 넣지 않는다 (제목 낱말만 같은 작품이 가깝게 나오는 것을 막음).
- **비슷한 작품**: 감독 · 작가 · 태그 · 장르 겹침 + 임베딩 유사도.
- **제작 · 출연 · 사람 화면**: 수집 때는 출연진을 작품당 10명만 저장한다. "전체 보기"를 열 때만 TMDB에서 전체 출연 · 제작진
  (제작진은 감독 · 각본 · 원작 · 음악 · 촬영)을 받아 오고, 사람을 누르면 그 사람의 전체 작품(TMDB combined_credits) 중
  우리 카탈로그(국내 OTT)에 있는 것만 카드로 보여 준다. 토크쇼 · 뉴스 · "본인" 출연은 뺀다. 결과는 12시간 서버에 기억해 둔다.

API: `GET/PUT /api/me/subscriptions`, `PUT/DELETE /api/titles/{id}/reaction|watched`, `GET /api/me/library`, `GET /api/me/marks`(카드에 그릴 내 표시 id), `GET /api/me/rows`,
`GET /api/me/starter`, `GET /api/search/semantic?q&mine&limit`, `GET /api/titles/{id}/credits`, `GET /api/people/{id}`

## 테스트

```bash
cd backend && ./gradlew test      # core · api · batch 모듈 전부. Docker 필요 (Testcontainers로 pgvector Postgres를 띄움)
cd frontend && npm run lint && npm run build   # 린트 · 타입 체크 · 빌드
cd frontend && npm run test:e2e   # Playwright e2e (PC · 모바일). API는 e2e/fixtures/api.json 가짜 응답이라 백엔드 없이 돈다
```

e2e 가짜 응답을 다시 받으려면 백엔드를 띄운 뒤 `node e2e/capture-fixtures.mjs`.
GitHub Actions(`.github/workflows/ci.yml`)가 푸시 · PR마다 백엔드 테스트와 화면 린트 · 빌드 · e2e를 돌린다.

## Step 0 — 검증 스크립트

```bash
TMDB_API_KEY=xxxx node scripts/step0/check-tmdb.mjs       # KR OTT 목록, 작품 수, 리뷰 수, IMDb 연결률
node scripts/step0/test-gemma.mjs gemma4:26b                # 로컬 Gemma 4 리뷰 분류 정확도와 속도
```

`scripts/step0/reviews-sample.json`은 테스트용으로 직접 작성한 예시 리뷰다. 실제 실험에서는 실제 리뷰에 라벨을 붙여 교체한다.
