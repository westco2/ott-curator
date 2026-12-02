-- 넷플릭스 공식 주간 TOP 10 (국가별). week는 집계 주의 마지막 날(일요일).
create table netflix_top10 (
    week          date        not null,
    category      text        not null check (category in ('FILMS', 'TV')),
    rank          int         not null check (rank between 1 and 10),
    show_title    text        not null,
    season_title  text,
    weeks_in_top10 int,
    primary key (week, category, rank)
);

-- 넷플릭스 영어 제목 → TMDB 작품. 한 번 찾으면 다시 검색하지 않는다 (title_id는 매번 tmdb_id로 다시 맞춤)
create table netflix_title_map (
    category    text        not null,
    show_title  text        not null,
    tmdb_id     int,
    title_id    bigint      references title (id) on delete set null,
    searched_at timestamptz not null default now(),
    primary key (category, show_title)
);
