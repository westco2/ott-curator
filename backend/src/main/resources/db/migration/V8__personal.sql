-- Step 5: 구독 OTT · 보고 싶어요 · 봤어요 (개인 사이트라 사용자 구분 없음)
-- 구독 중인 OTT. 비어 있으면 모든 OTT를 대상으로 한다.
create table user_subscription (
    provider_id integer     primary key references provider (id) on delete cascade,
    created_at  timestamptz not null default now()
);

-- 보고 싶어요와 봤어요는 따로 둔다: 본 작품도 다시 보고 싶을 수 있다 (둘 다 있으면 "다시 보기")
create table user_watchlist (
    title_id   bigint      primary key references title (id) on delete cascade,
    created_at timestamptz not null default now()
);
create table user_watched (
    title_id   bigint      primary key references title (id) on delete cascade,
    watched_at timestamptz not null default now()
);

-- Step 4.5 · 5: 작품 임베딩 (로컬 Ollama bge-m3, 1024차원, 길이 1로 정규화)
-- 작품이 수만 편이라 전체 비교(정확한 검색)도 수십 ms라 근사 색인(HNSW)은 두지 않는다.
-- 근사 색인은 필터(구독 OTT 등)와 같이 쓰면 결과가 모자랄 수 있다.
create table title_embedding (
    title_id   bigint      primary key references title (id) on delete cascade,
    model      text        not null,
    input_hash text        not null,
    embedding  vector(1024) not null,
    updated_at timestamptz not null default now()
);
