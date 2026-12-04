# 오늘 뭐 볼까? — OTT 통합 영화·드라마 탐색 + 리뷰 분석 + 추천 사이트 설계 계획

> 사이트 이름: **오늘 뭐 볼까?** (2026-12-03, 예전 이름 OTT Curator에서 변경). 코드 · 폴더 이름은 `ott-curator`를 그대로 쓴다.

## Context
여러 OTT(넷플릭스, 티빙, 웨이브, 쿠팡플레이, 디즈니+, 왓챠, 애플TV+, 프라임비디오)에 흩어진 영화·드라마를 한 곳에서 본다. 외부 평점과 리뷰를 모아 **긍정/부정을 분석하고 작품별 AI 한줄평**을 만든다. 나는 리뷰나 별점을 남기지 않고 **❤️ 선호 표시만** 하며, 사이트는 이 선호 표시를 바탕으로 알고리즘이 추천한다. 추천이 공정하게 돌도록 작품·평점·특징을 **정규화**하는 단계를 따로 둔다.
1단계는 혼자 쓰는 개인용이고, 쓸 만하면 광고를 붙여 배포할 예정이다. → "개인용 → 광고 수익화"로 넘어갈 때 라이선스가 바뀌는 지점을 처음부터 설계에 넣어 둔다.

## 1. 데이터 소스 조사 결과 (2026-12 기준)

| 항목 | 직접 가져올 수 있나 | 현실적인 방법 | 개인용 | 광고 붙인 뒤 |
|---|---|---|---|---|
| OTT 작품 목록 | ❌ 어떤 OTT도 공개 API 없음 | **TMDB Watch Providers** (`watch_region=KR`, 데이터 출처는 JustWatch) | ✅ | ⚠️ TMDB 상업 계약 필요. JustWatch 출처 표기 |
| OTT 자체 평점 | ❌ 넷플릭스는 별점 폐지. 다른 OTT도 외부 공개 안 함 | 사용 불가 | — | — |
| TMDB 평점·장르·키워드·리뷰 | ✅ 공식 API | TMDB v3 (`language=ko-KR`). 리뷰는 영문 위주이고 양이 적음 | ✅ | ⚠️ 상업 계약 |
| IMDb 평점 | ❌ 무료 API 없음 | IMDb 공식 데이터셋 `title.ratings.tsv.gz` (매일 갱신) | ✅ 비상업용 | ❌ 유료 라이선스 필요 |
| IMDb 유저 리뷰 | ❌ 데이터셋에 없고 크롤링은 금지 | 사용 안 함 | — | — |
| 네이버 | ❌ | 제외 (약관상 크롤링·광고 결합 금지) | — | — |
| 왓챠피디아·키노라이츠 (국내 평점과 코멘트) | ❌ 공개 API 확인 안 됨 | **Step 0에서 약관·robots.txt 확인 + 제휴 문의**. 허용 범위 안에서만 개인 모드 어댑터 작성 | ⚠️ 확인 후 결정 | 제휴가 없으면 끔 |

**리뷰 원문 취급 원칙 (저작권)**: 원문은 분석용으로만 내부에 저장한다(개인 모드). 화면에는 **분석 결과(긍정 비율, 장단점, AI 한줄평)만** 보여주고 원문은 재게시하지 않는다. 출처 링크는 붙인다. 상업 모드에서는 원문 보관 기간을 제한하고, 파생 데이터만 남긴다.

## 2. 아키텍처

**Spring Boot 4.2 (Java 21) + React(TypeScript, Vite SPA) + PostgreSQL(+pgvector)**. 포트폴리오로도 쓸 것을 고려한 선택이다.

```
~/ott-curator/
├─ backend/                         Spring Boot 4.2, Java 21, Gradle (Kotlin DSL)
│  └─ src/main/java/.../ottcurator/
│     ├─ source/       TmdbClient(RestClient), ImdbDatasetLoader, kr/(옵션) — SourceAdapter 인터페이스
│     ├─ normalize/    TitleMatcher, GenreMapper, TagDictionary, RatingNormalizer
│     ├─ review/       ReviewPreprocessor, ReviewAnalyzer, SummaryGenerator (Anthropic Java SDK)
│     ├─ recommend/    FeatureBuilder, TasteProfile, Ranker(MMR)
│     ├─ batch/        Spring Batch Job: collect → normalize → analyze → summarize → feature
│     ├─ api/          REST 컨트롤러 (titles, providers, preferences, recommendations, admin)
│     └─ domain/       JPA 엔티티와 Repository
│  └─ src/main/resources/db/migration/   Flyway 마이그레이션
├─ frontend/                        Vite 8 + React 19 + TypeScript
│     TanStack Query(서버 상태), React Router, Tailwind, Recharts(리뷰 여론 차트)
│     API 타입은 springdoc OpenAPI 스펙에서 openapi-typescript로 자동 생성
├─ docker-compose.yml               postgres(pgvector 이미지)
└─ .env   TMDB_API_KEY, ANTHROPIC_API_KEY, OLLAMA_URL=http://localhost:11434, ENABLE_KR_SOURCES=false, COMMERCIAL_MODE=false
```

**포트폴리오에서 강조할 수 있는 점**
- Spring Batch: chunk 처리, 재시작, skip/retry 정책 (IMDb 수백만 행 TSV 적재, 리뷰 분석 배치)
- 외부 API 클라이언트: Resilience4j로 rate limit, retry, circuit breaker
- 증분 처리: 입력 해시로 바뀐 작품만 재처리
- pgvector 유사도 검색과 직접 구현한 추천 랭킹(MMR)
- 테스트: JUnit5, Testcontainers(Postgres), WireMock(TMDB·Claude 응답 모킹)

**기술 선택 메모**
- ORM과 마이그레이션은 JPA(Hibernate 6) + Flyway를 쓴다. 벡터 컬럼은 `hibernate-vector`로 다룬다. 복잡한 집계 조회는 QueryDSL 또는 네이티브 쿼리로 처리한다.
- 스케줄은 `@Scheduled`로 Batch Job을 실행한다. 관리 화면에서 수동으로 실행할 수도 있게 한다.
- Claude 호출은 공식 Anthropic Java SDK를 쓰고, 리뷰 감성 분석은 Message Batches API로 보낸다.
- 인증은 처음엔 혼자 쓰므로 간단한 단일 계정(Spring Security, 세션)으로 시작한다. 배포 시 OAuth(카카오·구글)로 확장한다.
- **SEO 주의 (Vite SPA 선택에 따른 것)**: 광고 버전에서 검색 노출이 필요해지면 작품 상세 페이지만 사전 렌더링한다(`vite-plugin-ssr`/prerender 또는 백엔드에서 meta 태그 주입). 이 확장을 쉽게 하려고 라우트를 `/title/{tmdbId}-{slug}`처럼 검색 친화적으로 설계해 둔다.

모든 소스는 같은 `SourceAdapter` 인터페이스(`fetchTitles`, `fetchRatings`, `fetchReviews`)를 구현한다. `COMMERCIAL_MODE=true`로 바꾸면 비상업 소스(IMDb 데이터셋, 제휴 없는 국내 소스)가 `@ConditionalOnProperty`로 한 번에 꺼진다.

### 데이터 흐름 (worker 파이프라인)
```
수집(raw) → 정규화(canonical) → 리뷰 분석 → 작품 집계·한줄평 → 특징 벡터 → 추천
```
단계마다 결과를 DB에 저장하고 입력 해시를 남긴다. 바뀐 작품만 다시 처리한다(증분).

## 3. 수집
1. TMDB `discover/movie`, `discover/tv` + `watch_region=KR&with_watch_providers=...`로 OTT별 작품 목록을 받는다.
2. 작품마다 상세 정보, `external_ids`, `watch/providers`, `keywords`, `credits`, `reviews`를 가져온다.
3. IMDb `title.ratings.tsv.gz`를 매일 내려받아 일괄 반영한다.
4. (옵션) 국내 소스의 평점과 코멘트. 요청 간격을 넉넉히 두고 캐시한다.
5. 초기 전체 수집 이후에는 TMDB `/changes`로 매일 증분 수집한다.

## 4. 정규화 (`backend/.../normalize`)

### 4-1. 작품 정규화 (엔티티 매칭)
- **기준 키는 `tmdbId`**. IMDb는 `external_ids`로 정확히 연결한다.
- 국내 소스처럼 ID가 없는 소스는 다음 점수로 매칭한다: 제목 정규화(공백·특수문자·괄호 부제 제거, 한글/원제 둘 다 비교, 유사도) + 연도 ±1 + 감독 일치 + 영화/드라마 구분.
  - 신뢰도가 0.9 이상이면 자동 연결한다.
  - 0.9 미만이면 `MatchQueue`에 넣고 관리 화면에서 직접 확인한다.
- 드라마는 **시리즈 1건**으로 다룬다. 시즌 정보는 하위 데이터로 둔다.

### 4-2. 메타데이터 정규화
- **장르 표준화**: TMDB 영화 장르와 TV 장르는 ID 체계가 다르다(예: TV의 "Action & Adventure"). 이를 **공통 장르 약 18개**로 매핑한다.
- **태그 표준화**: TMDB 키워드와 LLM 태깅(`titleTagJob`, 로컬 Gemma가 사전 안에서만 고름)을 **통제 어휘(약 160개 태그 사전)**에 맞춘다. 동의어는 병합한다(예: "반전" = "plot twist" = "충격 결말"). 사전에 없는 태그는 후보 목록에 쌓았다가 주기적으로 사전에 추가한다.
- 국가와 언어는 ISO 코드로, 상영시간과 회차 수는 구간으로 바꾼다.

### 4-3. 평점 정규화
1. **척도 통일**: 소스마다 0~1로 바꾼다 (TMDB와 IMDb는 /10, 왓챠는 /5).
2. **투표 수 보정 (Bayesian)**: `(v·R + m·C) / (v + m)`. m과 C는 소스별로 정한다. 투표가 적은 작품의 극단적인 점수를 평균 쪽으로 당긴다.
3. **소스 편향 보정**: 소스별, 영화/드라마별로 **백분위**로 바꾼다. IMDb와 왓챠는 평점 분포 자체가 다르기 때문이다.
4. **장르 편향 보정**: 공포·코미디는 평점이 낮게 나오는 경향이 있으므로 장르 안의 백분위도 따로 계산한다. 추천 점수에는 이 값을 쓴다.
5. **통합 품질점수** = 소스별 백분위를 신뢰도(투표 수)로 가중 평균한 값 + 리뷰 긍정 비율(Wilson 하한값).

### 4-4. 추천 특징 정규화
- 특징 그룹(장르, 태그, 인물, 국가, 연대, 리뷰 측면, 임베딩)마다 **L2 정규화**를 한 뒤 그룹 가중치를 곱한다. 특정 그룹이 점수를 독점하지 않게 하기 위해서다.
- 태그는 TF-IDF를 쓴다. 너무 흔한 태그("드라마", "사랑")는 가중치가 자동으로 낮아진다.
- 인기도는 log 스케일로 바꾼다. 감독·배우는 2편 이상 등장한 인물만 특징으로 쓴다(희소성 방지).

## 5. 리뷰 분석 + AI 한줄평 (`backend/.../review`)

### 5-1. 리뷰 전처리
작품당 최대 N개(예: 100개)까지 처리한다.
- 언어를 감지한다.
- 중복과 스팸(너무 짧은 글, 같은 문장 반복, 거의 같은 글)을 제거한다.
- 텍스트 해시를 남겨서 이미 처리한 리뷰는 건너뛴다.

### 5-0. LLM 구성: 로컬 Gemma 4 우선 + Claude 보정
이 Mac에는 Ollama와 `gemma4:26b`, `gemma4:31b`가 이미 설치되어 있다. 그래서 리뷰 분류는 **로컬 Gemma 4가 기본으로 맡는다.**
- **장점**: 비용이 없다. 프롬프트를 바꿀 때마다 전체 리뷰를 부담 없이 다시 돌릴 수 있다. 리뷰 원문이 외부로 나가지 않는다(저작권·약관 측면에서도 유리).
- **약점**: 모호한 리뷰에 약하다. 반어("2시간 순삭… 내 인생에서"), 호불호가 섞인 리뷰, 신조어·밈, 아주 짧은 한줄 리뷰("ㅋㅋㅋ 이게 영화냐")에서 로컬 모델이 틀리기 쉽다.

**그래서 2단계로 처리한다 (confidence 라우팅):**
1. 모든 리뷰를 **Gemma 4(`gemma4:26b`)**가 분류한다. 출력에 `confidence`(0~1)와 `ambiguity_reason`(반어, 혼합, 너무 짧음, 맥락 부족)을 함께 받는다.
2. `confidence < 0.7`이거나, `mixed`이거나, 반어로 의심되는 리뷰만 **Claude Haiku 5.5**로 다시 판정한다 (Batches API). 예상 비율은 10~20%이며, Step 0에서 실측한다.
3. 두 결과가 다르면 Claude 결과를 채택하고 불일치를 기록한다. 불일치 사례는 Gemma 프롬프트의 few-shot 예시로 되먹임해서 점점 Claude 호출 비율을 줄인다.
4. 설정 `review.llm.escalation=claude|none`. `none`으로 두면 완전히 로컬로만 돌린다 (비용 0, 품질 다소 하락).

**구현**
- `LlmClient` 인터페이스 아래에 `OllamaLlmClient`(Ollama `/api/chat`, `format`에 JSON 스키마를 넣어 구조화 출력 강제)와 `ClaudeLlmClient`(Anthropic Java SDK)를 둔다.
- 처리량은 동시 요청 2~4개, 작품 단위 chunk로 처리하고 야간 배치로 돌린다. 리뷰 여러 개를 한 프롬프트에 묶어(예: 10개) 속도를 높인다.
- 결과에 `model`(gemma4:26b 또는 claude-haiku-5-5)과 `promptVersion`을 저장한다. 모델이나 프롬프트를 바꾸면 해당 리뷰만 다시 처리한다.

### 5-2. 리뷰 단위 분석
5-0의 라우팅에 따라 Gemma 4가 먼저 분석하고, 모호한 리뷰만 Claude가 다시 판정한다. 결과는 아래 구조화된 JSON으로 받는다.
```json
{ "sentiment": "positive|negative|mixed", "score": -1.0~1.0,
  "confidence": 0.0~1.0, "ambiguity_reason": null | "sarcasm|mixed|too_short|context",
  "aspects": { "연기": +1, "스토리": -1, "연출": 0, "영상미": +1, "음악": null, "결말": -1 },
  "highlights": ["배우 연기가 압도적", "후반부 전개가 늘어짐"],
  "spoiler": false }
```

### 5-3. 작품 단위 집계
- 긍정·부정·혼합 비율과 Wilson 하한값(리뷰 수가 적을 때 과대평가를 막는 값)
- 측면별 호불호 (예: 연기 92% 긍정, 결말 40% 긍정)
- 자주 나온 장점과 단점 키워드 (highlights 군집화)
- 리뷰 수와 언어 분포

### 5-4. AI 한줄평 (작품별)
한줄평은 사용자가 직접 보는 문장이라 품질이 중요하다. 그래서 Claude Sonnet 5.5(`claude-sonnet-5-5`)를 기본으로 쓴다. 작품당 1회만 생성하고 캐시하므로 비용이 적다. 설정 `summary.llm=gemma|claude`로 Gemma 4 31B로 바꿀 수 있게 하고, Step 0에서 두 모델의 결과를 나란히 비교해서 최종 결정한다.
- **입력**: 줄거리, 집계 결과, 대표 리뷰 몇 개의 highlights
- **출력**:
  - 한줄평 (40자 이내)
  - 장점 3개, 단점 2개
  - "이런 분께 추천 / 비추천"
  - 리뷰 여론 요약 한 문장 (예: "호평이 압도적이지만 결말은 호불호가 갈림")
- **규칙**: 원문을 그대로 인용하지 않는다. 스포일러를 금지한다. 리뷰가 10개 미만이면 "리뷰 부족"이라고 표시하고 줄거리와 태그만으로 만든다.
- **재생성**: 리뷰 수가 20% 이상 늘거나, 새 시즌이 나오면 다시 만든다.

### 5-5. 리뷰 분석 결과를 추천에 쓰는 방법
- 측면별 점수를 특징 벡터에 넣는다. 예를 들어 내가 선호한 작품들이 공통으로 "영상미"에서 높은 점수를 받았다면, 영상미 호평이 많은 작품의 점수가 올라간다.
- 리뷰 긍정 비율은 품질점수에 반영한다.
- AI가 뽑은 태그는 태그 사전을 거쳐 표준화한 뒤 특징으로 쓴다.

## 6. 추천 알고리즘 (`backend/.../recommend`, 선호 표시 기반)
입력은 ❤️ 선호와 🚫 관심없음뿐이다 (implicit feedback).
1. **작품 특징 벡터** (4-4에서 정규화한 것): 장르, 태그(TF-IDF), 감독·배우, 국가, 연대, 영화/드라마, 리뷰 측면 점수, 줄거리+한줄평 임베딩. pgvector에 저장한다.
2. **취향 프로필**: 선호한 작품 벡터의 가중 평균. 최근 선호일수록 가중치를 높인다(시간 감쇠). 관심없음은 약하게 뺀다.
3. **점수** = `α·코사인유사도 + β·품질점수(장르 내 백분위) + γ·신선도`
   - 필터: 내 구독 OTT에 있는 작품만, 이미 선호하거나 숨긴 작품은 제외
4. **다양성**: MMR로 비슷한 작품이 연달아 나오지 않게 한다.
5. **추천 이유**: "‘기생충’을 좋아하셨고, 연기·연출 호평이 많은 작품". 가장 많이 기여한 선호 작품과 특징을 보여준다.
6. **콜드스타트**: 처음 들어오면 인기작 20개 중 좋아하는 작품을 골라 시작한다.
7. (배포 후) 사용자가 늘면 협업 필터링(implicit ALS)을 섞는다.

α·β·γ와 그룹 가중치는 설정 파일로 빼서 직접 써 보면서 조정한다.

## 7. DB 스키마 (핵심 — JPA 엔티티 + Flyway)
- `Title` — tmdbId(PK 기준), imdbId, type, 한글·원제, 연도, 줄거리, 포스터, 공통 장르[], 국가
- `ExternalId` — titleId, source, externalId, matchConfidence / `MatchQueue` (확인 대기 중인 매칭)
- `Provider`, `TitleProvider` — OTT 제공 여부와 유형, firstSeenAt (신규 입고 판단용)
- `RatingRaw` — source, score, voteCount, fetchedAt
- `TitleQuality` — 소스별 정규화 백분위, 장르 내 백분위, 통합 품질점수
- `Review` — titleId, source, externalId, lang, textHash, text(개인 모드에서만 보관), sentiment, score, confidence, ambiguityReason, aspects(json), highlights[], spoiler, model, promptVersion, escalated, analyzedAt
- `TitleReviewSummary` — 긍정 비율, Wilson 값, 측면 집계(json), 장점[], 단점[], 한줄평, 추천 대상, 비추천 대상, model, inputHash, generatedAt
- `Tag`(통제 어휘, 동의어) / `TitleTag`(titleId, tagId, weight, source)
- `TitleCredit` — 감독, 주연 상위 5명
- `TitleFeature` — 정규화된 희소 벡터(json), embedding(vector)
- `Preference` — titleId, kind(`like` | `hide`), createdAt / `UserSettings` — 구독 OTT

## 8. 화면
- **홈**: "취향 저격", "좋아한 ○○와 비슷한 작품", "내 OTT에 새로 들어온 취향작"
- **목록**: OTT, 장르, 태그, 품질점수, 긍정 비율, 연도로 필터
- **카드**: 포스터, OTT 아이콘, 한줄평, 긍정 비율 배지, ❤️/🚫 버튼
- **상세**:
  - 평점 비교 (TMDB, IMDb, 국내, 통합 백분위)
  - 리뷰 여론 (긍정·부정 막대, 측면별 호불호 차트, 장점·단점)
  - AI 한줄평과 "이런 분께 추천"
  - 볼 수 있는 OTT, 비슷한 작품
- **내 취향**: 선호한 작품 목록, 취향 프로필 요약
- **관리**: 매칭 확인 대기열, 태그 사전 후보, 파이프라인 실행 현황
- **푸터**: TMDB와 JustWatch 출처 표기, "AI가 생성한 요약" 고지

## 8-1. 검색과 카테고리 탐색 (`backend/.../search`)

### 검색 방식 3가지 (검색창 하나로 통합)
1. **키워드 검색**
   - 대상: 한글 제목, 원제, 감독, 배우, 태그
   - **초성 검색**: "ㄱㅅㅊ" → 기생충
   - **오타·띄어쓰기 허용**: "기생 충", "기생층"도 찾음
   - 구현: PostgreSQL `pg_trgm`(유사도 검색) + 정규화한 검색용 컬럼(공백과 특수문자 제거, 초성 추출) + GIN 인덱스
2. **자동완성**: 입력하는 동안 작품, 인물, 태그를 섞어서 제안한다 (예: "봉" → 봉준호(감독), 봉오동 전투(작품)). 디바운스 200ms, 상위 8개.
3. **자연어 검색 (의미 검색)**: "비 오는 날 혼자 보기 좋은 잔잔한 영화" 같은 문장으로 찾는다.
   - 질의를 임베딩해서 작품 임베딩(줄거리, 한줄평, 태그)과 pgvector로 유사도를 비교한다.
   - 임베딩 모델: Claude는 임베딩 API가 없으므로 Voyage AI(다국어 모델) API를 쓰거나, 로컬 다국어 모델(예: bge-m3, Ollama)을 쓴다. 혼자 쓰는 동안은 비용이 없는 로컬 모델을 기본으로 한다. 추천의 임베딩 특징(6장)도 같은 모델을 쓴다.
   - 결과는 품질점수와 섞어서 순위를 매긴다.
   - 문장에 "넷플릭스", "2020년 이후" 같은 조건이 있으면 Claude Haiku로 필터 조건(JSON)을 뽑아 함께 적용한다.
   - 키워드로 판단되는 짧은 입력은 1번, 문장형 입력은 3번으로 자동 라우팅하고, 두 결과를 함께 보여준다.

### 필터 (패싯) — 검색 결과와 목록 모두 공통
- **OTT**: 여러 개 선택 가능, "내 구독 OTT만" 토글
- **분류**: 영화/드라마, 공통 장르, 태그(통제 어휘), 국가, 개봉 연도 범위, 상영시간·회차 구간
- **품질**: 통합 품질점수, 리뷰 긍정 비율, 최소 리뷰 수
- **리뷰 측면**: "연기 호평", "결말 호평", "영상미 호평" 같은 조건
- **상태**: 이번 주 신규 입고, 곧 내려가는 작품(데이터가 있을 때), 내가 숨긴 작품 제외
- 각 필터 옆에 해당 작품 수를 표시한다 (패싯 카운트).
- **정렬**: 관련도, 내 취향 일치도, 품질점수, 긍정 비율, 최신 입고, 개봉일

### 카테고리 탐색 페이지
- `/ott/{provider}` — OTT별 홈 (신규, 인기, 취향작)
- `/genre/{genre}`, `/tag/{tag}` — 장르·태그별 모음
- `/person/{id}` — 감독·배우의 작품 목록 (OTT에서 볼 수 있는 작품 우선)
- **큐레이션 컬렉션**: 태그 조합으로 자동 생성한다 (예: "반전 스릴러 × 넷플릭스", "가족과 보기 좋은 애니메이션")
- 모든 필터 상태를 URL 쿼리에 반영해서, 즐겨찾기와 공유가 가능하고 이후 SEO 확장에도 쓸 수 있게 한다.

### API
- `GET /api/search?q=&mode=auto|keyword|semantic&{filters}&sort=&page=`
- `GET /api/search/suggest?q=` (자동완성)
- `GET /api/titles?{filters}` (카테고리·목록 공통, 패싯 카운트 포함)
- 동적 필터 조합은 QueryDSL로 구성한다.

### 확장 옵션 (포트폴리오 강화용, 나중에)
- 작품이 많아지거나 검색 품질을 더 높이고 싶으면 **OpenSearch + nori(한국어 형태소 분석기)**로 옮긴다. `SearchService` 인터페이스 뒤에 숨겨 두어 Postgres 구현을 그대로 교체할 수 있게 한다.

## 9. 진행 단계 (하나씩)
- **Step 0 — 검증**:
  - TMDB 키 발급. KR provider 목록, provider별 작품 수, 작품당 리뷰 수 분포를 확인한다.
  - IMDb 매칭률을 확인한다.
  - 왓챠피디아·키노라이츠의 약관과 robots.txt를 확인하고 제휴 문의 초안을 만든다.
  - **모델 비교 실험**: 직접 라벨을 붙인 리뷰 100개(일부러 반어·혼합·짧은 리뷰를 30% 이상 섞음)를 준비한다. gemma4:26b, gemma4:31b, Claude Haiku의 정확도, 처리 속도(리뷰/초), confidence 보정 상태를 비교한다. 이 결과로 escalation 임계값과 기본 모델을 확정한다.
  - 한줄평 10개를 Gemma 4 31B와 Claude Sonnet으로 나란히 만들어 비교한다.
- **Step 1 준비**: 현재 이 Mac에는 JDK 17만 설치되어 있다 → `brew install openjdk@21` 필요 (Gradle은 wrapper를 쓰므로 따로 설치하지 않음. docker와 pnpm은 이미 있음)
- **Step 1**: 프로젝트 골격 (Spring Initializr: Web, JPA, Flyway, Batch, Validation, Security, Actuator / Vite React TS), docker-compose, 엔티티, TMDB·IMDb 수집 Batch Job
- **Step 2**: 정규화 (장르 매핑, 태그 사전 v1, 평점 정규화, 엔티티 매칭과 확인 대기열)
- **Step 3**: 리뷰 분석 파이프라인 (전처리 → 배치 감성·측면 분석 → 작품 집계 → AI 한줄평)
- **Step 4**: 검색 (키워드, 초성, 자동완성, 패싯 필터, 카테고리 페이지) + 웹 UI (목록, 상세, 리뷰 여론 화면)
- **Step 4.5**: 자연어 의미 검색 (임베딩 + 조건 추출). 임베딩이 Step 5에서 만들어지므로 그 뒤에 붙여도 된다. → ✅ 2026-12-03 (bge-m3 임베딩 + 규칙 기반 조건 보너스)
- **Step 5**: 선호/숨김, 구독 OTT 설정, 특징 벡터, 추천, MMR, 추천 이유 → ✅ 2026-12-03. 결정: 보고 싶어요 · 봤어요를 따로 둔다(본 작품도 다시 볼 수 있게). 봤어요는 '나를 위한 추천'에서만 빼고, 좋아요도 했으면 '다시 볼까요?' 줄. 취향은 평균 하나가 아니라 좋아요 작품별로 가까운 작품을 모은다(취향이 여러 갈래여도 뭉개지지 않게). 콜드스타트 기준 좋아요 3편.
- **Step 5.5 가족 계정** → ✅ 2026-12-03. 가족만 쓰고 나중에 포트폴리오로도 보여줄 예정 → 아이디 · 비밀번호 세션 로그인 + 로그인 상태 유지, 초대 코드 가입, 사람마다 표시 · 구독 · 추천 분리. 조회는 로그인 없이도 가능(포트폴리오 방문자). 프로필(비밀번호 없음)은 포트폴리오에 약하고, 카카오 · 구글 로그인은 배포(HTTPS 도메인) 때 얹는다.
- **Step 6**: (배포 결정 시) 상업 라이선스 처리, 원문 보관 정책 전환, 광고, 배포

## 10. 배포·수익화 전에 반드시 해결할 것
- TMDB 상업 계약 (광고 수익이 있으면 상업으로 간주됨)
- IMDb: 유료 라이선스를 사거나 화면에서 빼기
- 국내 소스: 제휴가 없으면 끄기
- 리뷰 원문: 보관을 최소화하고 파생 데이터만 남기기
- AI 생성 콘텐츠 고지
- 대안 검토: Watchmode, Streaming Availability 같은 유료 상업용 OTT API (KR 커버리지 확인 필요)

## 11. 검증 방법
- **백엔드**: `./gradlew test`. 정규화와 추천은 순수 단위 테스트, 리포지토리와 배치는 Testcontainers, 외부 API는 WireMock으로 테스트한다.
- **프론트엔드**: `pnpm build`(타입 체크 포함). 주요 화면은 Vitest와 Testing Library로 테스트한다.
- **통합 실행**: `docker compose up -d` → `./gradlew :api:bootRun` (잡을 돌릴 땐 `:batch:bootRun`도) → `npm run dev`. 브라우저에서 목록, 상세, 선호, 추천 흐름을 확인한다.
- **Step 0 출력**: provider 목록과 작품 수, 매칭률, 리뷰 수 분포, 감성 분석 샘플 30개
- **정규화 테스트**: 장르 매핑이 빠짐없이 되는지, 같은 작품이 소스별로 하나로 합쳐지는지, 투표 수 1개짜리 10점 작품이 상위에 오지 않는지
- **감성 분석 품질**: 라벨을 붙인 리뷰 100개 기준으로 Gemma 단독 정확도와 Gemma+Claude 라우팅 정확도를 따로 측정한다. 목표는 라우팅 적용 시 85% 이상이며, 모호한 리뷰 구간만 떼어서도 측정한다.
- **한줄평 점검**: 스포일러가 없는지, 원문을 그대로 쓰지 않았는지 샘플로 확인 (원문과 n-gram이 겹치는지 검사)
- **검색 테스트**: "ㄱㅅㅊ"로 기생충이 나오는지, "기생층"(오타)도 찾는지, 배우 이름으로 출연작이 나오는지, 필터 조합의 결과와 패싯 카운트가 일치하는지. 자연어 질의 10개를 직접 평가한다.
- **추천 단위 테스트**: 같은 장르만 선호하면 그 장르가 상위로 오는지, 숨긴 작품이 제외되는지, 구독 OTT 필터가 동작하는지
- **오프라인 hit rate**: 선호한 작품 일부를 빼 두고 추천 상위 20개 안에 다시 나오는지
- **수동 확인**: 웹에서 넷플릭스 필터 결과를 실제 넷플릭스 앱과 몇 개 대조
