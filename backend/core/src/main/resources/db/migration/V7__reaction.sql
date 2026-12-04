-- 내 반응 (개인 사이트라 사용자 구분 없음). LIKE = ❤️, DISLIKE = 🚫 (추천에서 뺀다)
create table user_reaction (
    title_id   bigint      primary key references title (id) on delete cascade,
    reaction   text        not null check (reaction in ('LIKE', 'DISLIKE')),
    created_at timestamptz not null default now()
);
