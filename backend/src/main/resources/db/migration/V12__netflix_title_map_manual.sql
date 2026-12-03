-- 넷플릭스 제목 연결: 제목이 정확히 같은 작품만 잇도록 규칙을 바꿨다 → 자동 연결은 지우고 새 규칙으로 다시 찾는다.
-- manual: 관리자가 직접 정한 연결 (자동 매칭이 덮어쓰지 않는다)
-- miss_reason: 못 찾은 이유 (NOT_IN_CATALOG: TMDB엔 있는데 한국 넷플릭스 작품으로 없음, NOT_ON_TMDB: 같은 제목이 TMDB에 없음)
alter table netflix_title_map add column manual boolean not null default false;
alter table netflix_title_map add column miss_reason text;
delete from netflix_title_map;
