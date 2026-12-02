-- 드라마 시즌별 평점. 시리즈 평점 하나로는 "시즌 1만 명작" 같은 차이가 묻힌다.
-- TMDB: 시즌 평균 점수(투표 수 없음) · IMDb: 에피소드 평점의 시즌 평균(투표 수 있음)
create table title_season (
    title_id            bigint  not null references title on delete cascade,
    season_number       integer not null,          -- 0 = 스페셜
    name                text,
    air_date            date,
    episode_count       integer,
    tmdb_score          numeric(4, 2),             -- 투표가 없으면(TMDB가 0.0을 줌) null
    tmdb_updated_at     timestamptz,
    imdb_score          numeric(4, 2),             -- 평점 있는 에피소드들의 단순 평균
    imdb_votes          integer,                   -- 그 에피소드들의 투표 수 합
    imdb_rated_episodes integer,
    imdb_updated_at     timestamptz,
    primary key (title_id, season_number)
);

-- IMDb 에피소드 → 시리즈 · 시즌 (title.episode.tsv.gz 중 우리 드라마 것만). IMDb 잡이 매번 다시 채운다.
create table imdb_episode (
    tconst         varchar(12) primary key,
    parent_tconst  varchar(12) not null,
    season_number  integer     not null,
    episode_number integer,
    rating         numeric(3, 1),
    votes          integer
);
create index imdb_episode_parent_idx on imdb_episode (parent_tconst, season_number);
