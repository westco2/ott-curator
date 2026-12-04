-- Step 1: 수집 원본(raw) 스키마. 정규화 · 리뷰 분석 · 추천 테이블은 이후 단계 마이그레이션에서 추가한다.
create extension if not exists vector;    -- 임베딩 (Step 5)
create extension if not exists pg_trgm;   -- 유사도 검색 (Step 4)

-- OTT (TMDB watch provider)
create table provider (
    id               integer primary key,          -- TMDB provider_id
    name             text        not null,
    logo_path        text,
    display_priority integer,
    enabled          boolean     not null default false,  -- 수집 대상 여부 (설정의 provider-names와 일치)
    updated_at       timestamptz not null default now()
);

create table title (
    id                bigserial primary key,
    type              varchar(5)  not null check (type in ('MOVIE', 'TV')),
    tmdb_id           integer     not null,
    imdb_id           varchar(16),
    title_ko          text,
    original_title    text,
    original_language varchar(8),
    overview          text,
    release_date      date,                         -- 영화: 개봉일, 드라마: 첫 방영일
    runtime_minutes   integer,                      -- 드라마는 회당 평균
    season_count      integer,
    episode_count     integer,
    poster_path       text,
    backdrop_path     text,
    origin_countries  text[]      not null default '{}',
    tmdb_popularity   double precision,
    detail_fetched_at timestamptz,                  -- null = 상세 미수집
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    unique (type, tmdb_id)
);
create index title_imdb_id_idx on title (imdb_id);
create index title_detail_fetched_idx on title (detail_fetched_at nulls first);

-- 작품 × OTT × 제공 방식. first_seen_at으로 "새로 들어온 작품"을 판단한다.
create table title_provider (
    title_id      bigint      not null references title on delete cascade,
    provider_id   integer     not null references provider,
    monetization  varchar(10) not null,   -- FLATRATE / FREE / ADS / RENT / BUY
    first_seen_at timestamptz not null default now(),
    last_seen_at  timestamptz not null default now(),
    primary key (title_id, provider_id, monetization)
);
create index title_provider_provider_idx on title_provider (provider_id, first_seen_at desc);

-- TMDB 장르 · 키워드 원본 (공통 장르 · 태그 사전으로의 정규화는 Step 2)
create table title_genre_raw (
    title_id      bigint  not null references title on delete cascade,
    tmdb_genre_id integer not null,
    name          text    not null,
    primary key (title_id, tmdb_genre_id)
);

create table title_keyword_raw (
    title_id        bigint  not null references title on delete cascade,
    tmdb_keyword_id integer not null,
    name            text    not null,
    primary key (title_id, tmdb_keyword_id)
);

create table person (
    id           integer primary key,   -- TMDB person id
    name         text not null,
    profile_path text
);

create table title_credit (
    title_id  bigint      not null references title on delete cascade,
    person_id integer     not null references person,
    role      varchar(10) not null check (role in ('DIRECTOR', 'CREATOR', 'CAST')),
    ord       integer     not null,
    character text,
    primary key (title_id, person_id, role)
);
create index title_credit_person_idx on title_credit (person_id);

-- 소스별 원본 평점 (정규화 점수는 Step 2의 title_quality)
create table rating_raw (
    title_id   bigint       not null references title on delete cascade,
    source     varchar(16)  not null,   -- TMDB / IMDB / ...
    score      numeric(5, 2) not null,  -- 소스 척도 그대로 (TMDB · IMDb는 0~10)
    vote_count integer      not null,
    fetched_at timestamptz  not null default now(),
    primary key (title_id, source)
);

-- 외부 리뷰 원본. 분석용으로만 보관하고 화면에 원문을 다시 게시하지 않는다.
create table review_raw (
    id                bigserial primary key,
    title_id          bigint      not null references title on delete cascade,
    source            varchar(16) not null,
    external_id       text        not null,
    author            text,
    content           text        not null,
    content_hash      char(64)    not null,   -- 이미 분석한 리뷰를 건너뛰는 데 사용 (Step 3)
    url               text,
    source_created_at timestamptz,
    fetched_at        timestamptz not null default now(),
    unique (source, external_id)
);
create index review_raw_title_idx on review_raw (title_id);
