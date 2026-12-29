-- 영어 제목: 원제가 영어가 아닌 작품(기생충 · 오징어 게임 · 종이의 집)을 "Parasite"처럼 영어 제목으로도 찾게 한다.
-- TMDB의 영어 번역 제목. 원제가 영어인 작품은 비어 있다.
alter table title
    add column title_en text,
    add column norm_en  text;   -- 검색용 (norm_title · norm_original과 같은 규칙, Java TitleNormalizer가 채운다)
create index title_norm_en_trgm on title using gin (norm_en gin_trgm_ops);

-- 돈을 더 내지 않고 볼 수 있는 곳 (구독 · 무료 · 광고). 대여 · 구매는 뺀다.
-- 카드의 OTT 표시 · 필터 · 홈 줄 · 추천은 title_provider가 아니라 이 뷰를 본다 (대여 · 구매는 작품 상세에서만 보여 준다).
create view title_ott as
select title_id, provider_id, monetization, first_seen_at, last_seen_at
from title_provider
where monetization in ('FLATRATE', 'FREE', 'ADS');

-- 줄거리는 통계를 모으지 않는다: 같은 값을 찾거나 정렬하는 곳이 없는데, 긴 한글을 정렬하느라 자동 분석이 새벽마다 10분 넘게 걸렸다.
alter table title alter column overview set statistics 0;
