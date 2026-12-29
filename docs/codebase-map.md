# 코드 지도

웹 서버(늘 켜짐)와 작업 서버(새벽 · 요청 때만)가 PostgreSQL 하나를 같이 쓰고 DB로만 연락한다.

## 폴더
- `backend/` Gradle 멀티모듈, 패키지 `dev.seomyeongin.ott`
  - `core/` 공용: `domain`(엔티티) · `config/OttProperties` · `source/tmdb|wikidata` · `review`(LLM) · `embed` · `ops`(`JobQueue` · `HomeChange`). 마이그레이션 `src/main/resources/db/migration`, 공용 설정 `ott-common.yml`, `src/testFixtures`(Testcontainers)
  - `api/` 웹 서버(`OttCuratorApiApplication`, 8097): `api`(작품 · 관리) · `auth` · `me` · `people` · `recommend` · `config`(보안)
  - `batch/` 작업 서버(`BatchApplication`, 포트 없음): `batch`(`*JobConfig`) · `ops`(`Worker` · `NightlyPipeline` · `DbBackup` · `JobRequestProcessor` · `Notifier`) · `normalize`(`TagDictionary` · `TagRules`) · `source/imdb|netflix|wikidata` · `review` · `tagging` · `embed`
- `frontend/src/` `main.tsx` · `App.tsx`(라우트) · `pages/` · `components/`(부품 · 훅) · `api/client.ts`. `frontend/e2e/`(가짜 응답 `fixtures/api.json`)
- `scripts/macos/` 상시 운영(`install-service.sh` · `run.sh` · `run-worker.sh`), DB 백업 · 되돌리기(`backup-db.sh` · `restore-db.sh`)
- `docker-compose.yml` pgvector/pgvector:pg17, `127.0.0.1:5435`
- `.github/workflows/ci.yml` CI

## 스택
- Java 21, Spring Boot 4.2.0(webmvc · security · data-jpa · flyway · restclient · batch-jdbc), Gradle 9.9.3, anthropic-java 3.3.0
- PostgreSQL 17 + pgvector, Flyway, JUnit 5 + Testcontainers
- React 19.3, TypeScript 7.0, Vite 8.4, React Router 7, TanStack Query 5, oxlint, Playwright 1.65
- 외부: TMDB, IMDb 데이터셋, 넷플릭스 TOP10, Wikidata, Ollama, Claude

## 실행 · 검사
- DB `docker compose up -d`
- `cd backend && ./gradlew :api:bootRun`, 작업 서버 `OTT_WORKER_IDLE_EXIT=0 ./gradlew :batch:bootRun`
- `cd frontend && npm run dev`(5175, `/api`는 8097로)
- 검사: `cd frontend && npm run lint && npm run build && npm run test:e2e`, `cd backend && ./gradlew test`(Docker 필요)
- e2e는 빌드 결과(vite preview)로, 포트는 `E2E_PORT` 또는 빈 포트 자동(`playwright.config.ts`)

## 관례
- 계층 폴더 대신 기능별 패키지. `*Controller`, 잡 `*JobConfig`, DB 접근은 JdbcClient 위주(JPA 저장소 2개)
- 테스트: 모듈별 `src/test` 같은 패키지, `*Test` · `*IntegrationTest`(DB)
- 마이그레이션 `V<번호>__<이름>.sql`(V1~V18), `ddl-auto: validate` → 스키마는 Flyway만
- 설정은 `OttProperties`(`ott.*`)
- 커밋: 한국어로 무엇을 · 왜, 제목 끝 `(OTT-n)`

## 위험한 곳
- 데이터: 적용된 V파일은 고치지 말고 새 번호를 더한다. `install-service.sh`는 배치 중 새 마이그레이션이 있으면 멈춘다 → 추가만, 삭제 · 이름 바꾸기는 배치가 쉴 때. 임베딩 모델을 바꾸면 V8의 `vector(1024)`도
- 인증: `api/config/SecurityConfig.java`(`/api/admin/**` Basic, 나머지 폼 로그인 · remember-me · CSRF), `api/auth/`(`CurrentUser` 사용자 구분 · 체험 계정 · 주인 계정), `app_user` · `persistent_logins`
- 공개 API: `/api/**` 컨트롤러 8개. 화면 `api/client.ts` · e2e 가짜 응답과 묶임
- 대기열 · 배치: `JobQueue`(`job_request`, 잡 이름 목록) · `Worker`(advisory lock, 할 일 없으면 종료) · `NightlyPipeline`, `BATCH_*`는 V16, 홈 캐시는 LISTEN/NOTIFY
- 비밀값: `ott-common.yml` · batch `application.yml`이 `DB_*` · `TMDB_API_KEY` · `ANTHROPIC_API_KEY` · `OTT_ADMIN_*` · `OTT_OWNER_*` · `OTT_INVITE_CODE` · `OTT_TELEGRAM_*` · `OTT_NOTIFY_URL` · `OTT_BACKUP_DIR`을 읽는다. 목록 `.env.example`, `run.sh`가 `.env`를 읽음

## 문서
- `docs/project/tables.yaml` 앱 테이블 37개(BATCH_* 제외)
- `docs/project/overview.yaml` · `architecture.yaml` · `screens.yaml`
- `README.md` 실행 · 운영 · 관리 API
