-- LLM 태깅(titleTagJob) 기록: 같은 입력이면 다시 묻지 않는다.
-- 태그 자체는 title_tag(source = 'LLM', weight = 확신도)에 들어간다.
create table title_tag_run (
    title_id    bigint      primary key references title on delete cascade,
    model       text        not null,
    input_hash  text        not null,
    tag_count   integer     not null,
    tagged_at   timestamptz not null default now()
);
