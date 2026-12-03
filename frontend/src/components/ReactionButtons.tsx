import { Ban, Check, Heart } from 'lucide-react'
import { useMarkActions } from './useMarks'

/**
 * 작품 상세의 표시 버튼: 좋아요 · 봤어요 · 관심 없음.
 * 좋아요했지만 아직 안 봤으면 홈 "보고 싶어요" 줄에, 봤고 좋아요했으면 "다시 볼까요?" 줄에 나온다.
 * 관심 없음은 추천에서만 빠지고, 다른 목록에서는 흐리게 보인다.
 */
export function MarkButtons({ id, watchedAt }: { id: number; watchedAt: string | null }) {
  const m = useMarkActions(id)
  return (
    <div className="reactions" role="group" aria-label="내 표시">
      <button className={`reaction like${m.liked ? ' on' : ''}`} aria-pressed={m.liked} onClick={m.toggleLike}>
        <Heart size={18} fill={m.liked ? 'currentColor' : 'none'} aria-hidden /> 좋아요
      </button>
      <button className={`reaction seen${m.watched ? ' on' : ''}`} aria-pressed={m.watched} onClick={m.toggleWatched}
        title={m.watched && watchedAt ? `${watchedAt.slice(0, 10)}에 표시` : undefined}>
        <Check size={18} aria-hidden /> 봤어요
      </button>
      <button className={`reaction dislike${m.disliked ? ' on' : ''}`} aria-pressed={m.disliked} onClick={m.toggleDislike}>
        <Ban size={18} aria-hidden /> 관심 없음
      </button>
      {m.failed && <span className="error-text">저장하지 못했어요</span>}
    </div>
  )
}

/**
 * 카드 위 작은 표시 버튼 (마우스를 올리면 보인다). 이미 누른 표시는 항상 보인다.
 * 카드 링크 바깥(형제)에 둔다 — 링크 안에 버튼을 넣으면 잘못된 HTML이 된다.
 */
export function CardMarks({ id, name, focusable = true }: { id: number; name: string; focusable?: boolean }) {
  const m = useMarkActions(id)
  const tab = focusable ? 0 : -1
  return (
    <div className="card-marks" role="group" aria-label={`${name} 표시`}>
      <button className={`card-mark like${m.liked ? ' on' : ''}`} aria-pressed={m.liked} aria-label="좋아요" title="좋아요"
        tabIndex={tab} onClick={m.toggleLike}>
        <Heart size={15} fill={m.liked ? 'currentColor' : 'none'} aria-hidden />
      </button>
      <button className={`card-mark seen${m.watched ? ' on' : ''}`} aria-pressed={m.watched} aria-label="봤어요" title="봤어요"
        tabIndex={tab} onClick={m.toggleWatched}>
        <Check size={15} strokeWidth={m.watched ? 3 : 2} aria-hidden />
      </button>
      <button className={`card-mark dislike${m.disliked ? ' on' : ''}`} aria-pressed={m.disliked} aria-label="관심 없음" title="관심 없음"
        tabIndex={tab} onClick={m.toggleDislike}>
        <Ban size={15} aria-hidden />
      </button>
    </div>
  )
}
