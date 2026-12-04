-- 의견 없음: 줄거리 소개 · 홍보 링크 · 가사 · 관계없는 글처럼 작품에 대한 평가가 없는 리뷰.
-- 감정 집계 · 한줄평 입력에서 뺀다 (예전에는 억지로 긍정 · 부정 · 혼합 중 하나를 붙였다)
alter table review_analysis drop constraint review_analysis_sentiment_check;
alter table review_analysis add constraint review_analysis_sentiment_check
    check (sentiment in ('POSITIVE', 'NEGATIVE', 'MIXED', 'NONE'));
