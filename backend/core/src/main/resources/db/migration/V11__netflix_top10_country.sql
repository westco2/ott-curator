-- 넷플릭스 TOP 10을 나라별로 (한국 + 미국). 지금까지 저장한 건 모두 한국
alter table netflix_top10 add column country char(2) not null default 'KR';
alter table netflix_top10 drop constraint netflix_top10_pkey;
alter table netflix_top10 add primary key (country, week, category, rank);
