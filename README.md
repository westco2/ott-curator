# ott-curator

OTT(넷플릭스·티빙·웨이브·쿠팡플레이·디즈니+ 등) 작품을 한 곳에서 보고, 평점과 리뷰를 분석해 선호 표시 기반으로 추천하는 개인용 사이트.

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
| `imdbRatingsJob` | IMDb 공식 평점 데이터셋 다운로드 → 우리 DB에 있는 작품만 평점 반영 (비상업 모드에서만) |

```bash
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/tmdbCollectJob   # 실행 (비동기)
curl -u admin:비밀번호 localhost:8097/api/admin/jobs                           # 최근 실행 상태
curl -u admin:비밀번호 -X POST localhost:8097/api/admin/jobs/executions/{id}/restart  # 실패한 실행 이어서
```

TMDB 잡을 먼저 실행해 작품을 모은 뒤 IMDb 잡을 실행한다. 매일 자동 실행은 `OTT_SCHEDULE_ENABLED=true`로 켠다 (기본 꺼짐).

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
