import { Ban, Check, ChevronRight, Heart } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router'
import { TMDB_IMAGE, type TitleCard } from '../api/client'
import { closeMarkSheet, useMarkSheet } from './sheetStore'
import { QualityBadge } from './TitleCardView'
import { ProviderLogo } from './ProviderLogo'
import { trustedScore } from './scores'
import { useProviders } from './useProviders'
import { showToast } from './toast'
import { useAuth } from './useAuth'
import { useCanHover } from './useCanHover'
import { useMarkActions } from './useMarks'

const HINT_KEY = 'hint.longPress'
const MAX_LOGOS = 4

/**
 * 휴대폰: 카드를 길게 누르면 아래에서 올라오는 시트. PC에서 카드에 마우스를 올리면 보이는 평점 · OTT를 보여 주고,
 * 상세에 가지 않고 좋아요 · 봤어요 · 관심 없음을 바로 표시한다.
 * 눌러도 시트는 열린 채라 여러 개를 함께 바꿀 수 있다 (알림 · 되돌리기는 시트를 가리지 않게 화면 위에).
 * 로그인한 휴대폰 사용자에게는 처음 한 번 길게 누를 수 있다고 알려 준다.
 */
export function MarkSheet() {
  const card = useMarkSheet()
  const { pathname } = useLocation()
  const { user } = useAuth()
  const canHover = useCanHover()

  // 다른 화면으로 가면 닫는다
  useEffect(() => closeMarkSheet(), [pathname])

  useEffect(() => {
    if (!user || canHover || localStorage.getItem(HINT_KEY)) return
    const t = window.setTimeout(() => {
      localStorage.setItem(HINT_KEY, '1')
      showToast('카드를 길게 누르면 평점 · OTT를 보고 바로 표시할 수 있어요')
    }, 1500)
    return () => window.clearTimeout(t)
  }, [user, canHover])

  return card ? <Sheet key={card.id} card={card} /> : null
}

function Sheet({ card }: { card: TitleCard }) {
  const name = card.titleKo ?? card.originalTitle ?? ''
  const m = useMarkActions(card.id, name)
  const sheet = useRef<HTMLDivElement>(null)
  const { byId } = useProviders()
  /** OTT가 많으면 처음엔 MAX_LOGOS개만, +N을 누르면 모두 (줄이 넘치면 다음 줄로) */
  const [allLogos, setAllLogos] = useState(false)
  const imdb = trustedScore(card.imdbScore, card.imdbVotes)
  const tmdb = trustedScore(card.tmdbScore, card.tmdbVotes)
  const providers = card.providerIds.filter((id) => byId.has(id))
  const shown = allLogos ? providers : providers.slice(0, MAX_LOGOS)

  useEffect(() => {
    sheet.current?.focus()
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && closeMarkSheet()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  return (
    <div className="sheet-backdrop" onClick={closeMarkSheet}>
      <div
        className="sheet"
        ref={sheet}
        role="dialog"
        aria-modal="true"
        aria-label={`${name} 표시`}
        tabIndex={-1}
        onClick={(e) => e.stopPropagation()}
      >
        <span className="sheet-grabber" aria-hidden />
        <div className="sheet-head">
          {card.posterPath && <img src={`${TMDB_IMAGE}/w185${card.posterPath}`} alt="" />}
          <div>
            <h2>{name}</h2>
            <p className="muted">
              {[card.type === 'MOVIE' ? '영화' : '드라마', card.releaseDate?.slice(0, 4), card.genres.slice(0, 2).join(' · ')].filter(Boolean).join(' · ')}
              <QualityBadge pct={card.qualityPct} prefix=" · " />
            </p>
            <div className="sheet-info">
              <span className="sheet-scores">
                {imdb != null && <span>IMDb <b>{imdb.toFixed(1)}</b></span>}
                {tmdb != null && <span>TMDB <b>{tmdb.toFixed(1)}</b></span>}
                {imdb == null && tmdb == null && <span className="muted">아직 평점 없음</span>}
              </span>
              {providers.length > 0 && (
                <span className="sheet-providers" aria-label="볼 수 있는 OTT">
                  {shown.map((id) => {
                    const p = byId.get(id)!
                    return <ProviderLogo key={id} id={id} name={p.name} logoPath={p.logoPath} />
                  })}
                  {!allLogos && providers.length > MAX_LOGOS && (
                    <button className="sheet-more-logos" onClick={() => setAllLogos(true)} aria-label={`OTT ${providers.length - MAX_LOGOS}곳 더 보기`}>
                      +{providers.length - MAX_LOGOS}
                    </button>
                  )}
                </span>
              )}
            </div>
          </div>
        </div>
        <div className="sheet-marks" role="group" aria-label="내 표시">
          <button className={`reaction like${m.liked ? ' on' : ''}`} aria-pressed={m.liked} onClick={m.toggleLike}>
            <Heart size={20} fill={m.liked ? 'currentColor' : 'none'} aria-hidden /> 좋아요
          </button>
          <button className={`reaction seen${m.watched ? ' on' : ''}`} aria-pressed={m.watched} onClick={m.toggleWatched}>
            <Check size={20} strokeWidth={m.watched ? 3 : 2} aria-hidden /> 봤어요
          </button>
          <button className={`reaction dislike${m.disliked ? ' on' : ''}`} aria-pressed={m.disliked} onClick={m.toggleDislike}>
            <Ban size={20} aria-hidden /> 관심 없음
          </button>
        </div>
        <Link to={`/title/${card.id}`} className="sheet-detail" onClick={closeMarkSheet}>
          자세히 보기 <ChevronRight size={18} aria-hidden />
        </Link>
      </div>
    </div>
  )
}

/** 휴대폰 카드 포스터 위 작은 표시 (좋아요 · 봤어요). 관심 없음은 카드가 흐려지는 것으로 보인다 */
export function MarkBadges({ liked, watched }: { liked: boolean; watched: boolean }) {
  if (!liked && !watched) return null
  return (
    <span className="mark-badges" aria-hidden>
      {liked && <span className="mark-badge like"><Heart size={11} fill="currentColor" /></span>}
      {watched && <span className="mark-badge seen"><Check size={11} strokeWidth={3} /></span>}
    </span>
  )
}
