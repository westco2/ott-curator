-- Step 2: 정규화. 원본(raw)은 그대로 두고, 표준화한 결과를 별도 테이블에 둔다 (언제든 다시 계산 가능).

-- 4-1. 작품 정규화: 검색 · 매칭용 정규화 제목 (Java TitleNormalizer가 채운다)
alter table title
    add column norm_title     text,   -- 한글 제목: 소문자 · 공백 · 기호 · 괄호 부제 제거
    add column norm_original  text,   -- 원제
    add column choseong       text,   -- 한글 제목 초성 (ㄱㅅㅊ)
    add column normalized_at  timestamptz;
create index title_norm_title_trgm on title using gin (norm_title gin_trgm_ops);
create index title_norm_original_trgm on title using gin (norm_original gin_trgm_ops);
create index title_choseong_idx on title (choseong text_pattern_ops);

-- 외부 소스(왓챠피디아 등)의 작품 ID ↔ 우리 작품. 신뢰도가 낮으면 match_queue에서 사람이 확인한다.
create table external_id (
    source      varchar(16) not null,
    external_id text        not null,
    title_id    bigint      not null references title on delete cascade,
    confidence  real        not null,
    matched_by  varchar(10) not null check (matched_by in ('AUTO', 'MANUAL')),
    matched_at  timestamptz not null default now(),
    primary key (source, external_id)
);
create index external_id_title_idx on external_id (title_id);

create table match_queue (
    id                 bigserial primary key,
    source             varchar(16) not null,
    external_id        text        not null,
    external_title     text        not null,
    external_year      integer,
    external_type      varchar(5),
    candidate_title_id bigint references title on delete set null,
    confidence         real,
    status             varchar(10) not null default 'PENDING' check (status in ('PENDING', 'ACCEPTED', 'REJECTED')),
    created_at         timestamptz not null default now(),
    resolved_at        timestamptz,
    unique (source, external_id)
);

-- 4-2. 공통 장르: TMDB 영화 장르와 TV 장르(예: "Action & Adventure")를 하나의 체계로
create table genre (
    code    varchar(20) primary key,
    name_ko text    not null,
    sort    integer not null
);

create table genre_mapping (
    tmdb_genre_id integer     not null,
    genre_code    varchar(20) not null references genre,
    primary key (tmdb_genre_id, genre_code)
);

create table title_genre (
    title_id   bigint      not null references title on delete cascade,
    genre_code varchar(20) not null references genre,
    primary key (title_id, genre_code)
);
create index title_genre_genre_idx on title_genre (genre_code);

insert into genre (code, name_ko, sort) values
    ('DRAMA', '드라마', 1), ('COMEDY', '코미디', 2), ('ACTION', '액션', 3), ('ADVENTURE', '모험', 4),
    ('THRILLER', '스릴러', 5), ('CRIME', '범죄', 6), ('MYSTERY', '미스터리', 7), ('HORROR', '공포', 8),
    ('ROMANCE', '로맨스', 9), ('SCIFI', 'SF', 10), ('FANTASY', '판타지', 11), ('ANIMATION', '애니메이션', 12),
    ('FAMILY', '가족', 13), ('DOCUMENTARY', '다큐멘터리', 14), ('HISTORY', '역사', 15), ('WAR', '전쟁', 16),
    ('MUSIC', '음악', 17), ('WESTERN', '서부', 18), ('REALITY', '예능·리얼리티', 19);

-- TMDB 장르 ID는 영화/TV 통틀어 고유하다. TV 전용 묶음 장르는 두 개로 나눈다.
insert into genre_mapping (tmdb_genre_id, genre_code) values
    (18, 'DRAMA'), (35, 'COMEDY'), (28, 'ACTION'), (12, 'ADVENTURE'), (53, 'THRILLER'), (80, 'CRIME'),
    (9648, 'MYSTERY'), (27, 'HORROR'), (10749, 'ROMANCE'), (878, 'SCIFI'), (14, 'FANTASY'), (16, 'ANIMATION'),
    (10751, 'FAMILY'), (99, 'DOCUMENTARY'), (36, 'HISTORY'), (10752, 'WAR'), (10402, 'MUSIC'), (37, 'WESTERN'),
    -- TV 전용
    (10759, 'ACTION'), (10759, 'ADVENTURE'),      -- Action & Adventure
    (10765, 'SCIFI'), (10765, 'FANTASY'),         -- Sci-Fi & Fantasy
    (10768, 'WAR'),                               -- War & Politics (정치는 태그로)
    (10762, 'FAMILY'),                            -- Kids
    (10764, 'REALITY'), (10767, 'REALITY'),       -- Reality, Talk
    (10766, 'DRAMA'),                             -- Soap
    (10763, 'DOCUMENTARY');                       -- News
    -- 10770 TV 영화는 형식이라 장르로 쓰지 않는다

-- 4-2. 태그 사전 (통제 어휘). 내용은 resources/normalize/tags.tsv에서 잡이 동기화한다.
create table tag (
    id       serial primary key,
    code     varchar(40) not null unique,
    name_ko  text        not null,
    category varchar(12) not null,   -- SOURCE · FORMAT · THEME · SETTING · MOOD · STYLE
    active   boolean     not null default true
);

-- 동의어: TMDB 키워드 · LLM이 뽑은 표현(소문자 정규화) → 태그. 한 표현이 여러 태그에 걸릴 수 있다.
create table tag_synonym (
    term   text    not null,
    tag_id integer not null references tag on delete cascade,
    primary key (term, tag_id)
);

create table title_tag (
    title_id bigint      not null references title on delete cascade,
    tag_id   integer     not null references tag on delete cascade,
    source   varchar(16) not null,   -- TMDB_KEYWORD · LLM(Step 3)
    weight   real        not null default 1.0,
    primary key (title_id, tag_id, source)
);
create index title_tag_tag_idx on title_tag (tag_id);

-- 사전에 없는 키워드를 빈도순으로 모아 두었다가 사전에 추가한다.
create table tag_candidate (
    term        text primary key,
    title_count integer     not null,
    updated_at  timestamptz not null default now()
);

-- 4-3. 평점 정규화 결과. 매번 전체를 다시 계산한다.
create table title_quality (
    title_id       bigint primary key references title on delete cascade,
    tmdb_bayes     numeric(5, 3),   -- 투표 수 보정 점수 (0~1)
    tmdb_pct       numeric(5, 4),   -- 소스 · 영화/드라마 안 백분위 (0~1)
    imdb_bayes     numeric(5, 3),
    imdb_pct       numeric(5, 4),
    combined_pct   numeric(5, 4),   -- 소스 백분위를 신뢰도(투표 수)로 가중 평균
    genre_pct      numeric(5, 4),   -- 같은 장르 안에서의 백분위 평균 (장르 편향 보정)
    popularity_pct numeric(5, 4),   -- TMDB 인기도 백분위
    review_wilson  numeric(5, 4),   -- 리뷰 긍정 비율 Wilson 하한 (Step 3)
    quality_score  numeric(5, 4),   -- 통합 품질점수
    computed_at    timestamptz not null default now()
);
create index title_quality_score_idx on title_quality (quality_score desc nulls last);
