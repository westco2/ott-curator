-- 매일 받는 OTT별 작품 목록(discover)에서 본 (작품, OTT) — 저장된 OTT 정보와 달라 보이는 작품은 7일을 기다리지 않고 그날 상세를 다시 받는다
create table discover_seen (
    title_id    bigint      not null references title(id) on delete cascade,
    provider_id int         not null,
    seen_at     timestamptz not null default now(),
    primary key (title_id, provider_id)
);

-- OTT × 종류별 목록 수집 기록. complete: TMDB 페이지 한도(1만 건)에 걸리지 않고 끝까지 받았다
-- (끝까지 받은 목록에서만 "목록에 없음 = 내려갔을 수 있음"으로 본다)
create table discover_run (
    provider_id int         not null,
    type        text        not null,
    started_at  timestamptz not null,
    finished_at timestamptz,
    complete    boolean     not null default false,
    primary key (provider_id, type)
);
