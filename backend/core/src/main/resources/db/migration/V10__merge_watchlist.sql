-- 표시를 좋아요 · 봤어요 · 관심 없음 셋으로 줄인다. "보고 싶어요"는 좋아요로 합친다
--   좋아요 + 아직 안 봄 = 보고 싶어요, 좋아요 + 봤어요 = 다시 볼까요?  (따로 저장하지 않고 조합으로 보여 준다)
-- 이미 관심 없음으로 표시한 작품은 그대로 둔다 (서로 반대인 표시라 좋아요로 덮지 않는다)
insert into user_reaction (user_id, title_id, reaction, created_at)
select user_id, title_id, 'LIKE', created_at from user_watchlist
on conflict (user_id, title_id) do nothing;

drop table user_watchlist;
