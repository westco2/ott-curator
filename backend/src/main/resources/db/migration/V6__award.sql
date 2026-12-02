-- 수상 · 후보 기록 (위키데이터, CC0). year가 없으면 0.
create table title_award (
    title_id  bigint  not null references title (id) on delete cascade,
    award_qid text    not null,                 -- 위키데이터 상 항목 (예: Q102427 아카데미 작품상)
    result    text    not null check (result in ('WON', 'NOMINATED')),
    year      int     not null default 0,
    name_en   text,
    name_ko   text,
    ceremony  text,                             -- 주요 시상식 이름 (아카데미상, 칸 영화제 …). 그 밖의 시상식은 null
    primary key (title_id, award_qid, result, year)
);
create index title_award_ceremony_idx on title_award (ceremony) where ceremony is not null;
