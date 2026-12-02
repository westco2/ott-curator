-- Step 3: 리뷰 분석. 원문(review_raw)은 그대로 두고 전처리 · 분석 · 집계 결과를 따로 둔다.

-- 5-1 전처리 결과: 언어, 분석에서 뺀 이유 (null이면 분석 대상)
alter table review_raw
    add column lang            varchar(8),
    add column excluded_reason varchar(12) check (excluded_reason in ('TOO_SHORT', 'DUPLICATE', 'OVER_LIMIT'));

-- 5-2 리뷰 단위 분석. content_hash · prompt_version이 바뀌면 다시 분석한다.
create table review_analysis (
    review_id        bigint primary key references review_raw on delete cascade,
    content_hash     char(64)    not null,
    sentiment        varchar(8)  not null check (sentiment in ('POSITIVE', 'NEGATIVE', 'MIXED')),
    score            real        not null,             -- -1 ~ 1
    confidence       real        not null,             -- 0 ~ 1
    ambiguity_reason varchar(10),                      -- SARCASM · MIXED · TOO_SHORT · CONTEXT
    aspects          jsonb       not null default '{}', -- {"ACTING": 1, "ENDING": -1, ...} 언급된 측면만
    highlights       text[]      not null default '{}', -- 한국어로 바꿔 쓴 핵심 의견 (원문 인용 아님)
    spoiler          boolean     not null default false,
    model            varchar(40) not null,
    prompt_version   integer     not null,
    -- 재판정: NONE(확신 높음) · PENDING(확신 낮은데 Claude를 못 씀) · DONE(Claude가 다시 판정)
    escalation       varchar(8)  not null default 'NONE' check (escalation in ('NONE', 'PENDING', 'DONE')),
    local_sentiment  varchar(8),                       -- 재판정 전 로컬 모델 결과 (불일치 기록용)
    analyzed_at      timestamptz not null default now()
);
create index review_analysis_escalation_idx on review_analysis (escalation) where escalation = 'PENDING';

-- 5-3 작품 단위 집계 + 5-4 한줄평
create table title_review_summary (
    title_id             bigint primary key references title on delete cascade,
    review_count         integer       not null,
    positive_count       integer       not null,
    negative_count       integer       not null,
    mixed_count          integer       not null,
    positive_ratio       numeric(5, 4),          -- (긍정 + 혼합/2) / 전체
    wilson               numeric(5, 4),          -- 긍정 비율 Wilson 하한 (95%)
    aspects              jsonb         not null default '{}', -- {"ACTING": {"pos": 3, "neg": 1, "neu": 0}, ...}
    languages            jsonb         not null default '{}', -- {"en": 12, "ko": 1}
    stats_updated_at     timestamptz   not null default now(),
    -- 한줄평 (생성 전이면 null)
    one_liner            text,
    pros                 text[],
    cons                 text[],
    recommend_for        text,
    not_for              text,
    consensus            text,
    insufficient_reviews boolean,                -- 리뷰가 적어 줄거리 · 태그 위주로 만든 경우
    summary_model        varchar(40),
    summary_input_hash   char(64),
    summary_review_count integer,
    summary_generated_at timestamptz
);
