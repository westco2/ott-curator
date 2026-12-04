import { useLayoutEffect, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router'
import { TMDB_IMAGE, type HomeRow, type MissingEntry, type TitleCard } from '../api/client'
import { ChevronLeft, ChevronRight, Heart, Info } from 'lucide-react'
import { QualityBadge } from './TitleCardView'
import { trustedScore } from './scores'
import { CardMarks } from './ReactionButtons'
import { MarkBadges } from './MarkSheet'
import { openMarkSheet } from './sheetStore'
import { longPress } from './longPress'
import { useCanHover } from './useCanHover'
import { useMarks } from './useMarks'
import { ProviderLogo } from './ProviderLogo'
import { useProviders } from './useProviders'

const GAP = 12
/** 작품이 적은 줄에서 카드가 커질 수 있는 한도 (최소 크기의 배수) */
const MAX_GROW = 1.4
/** (주소 기록 key, 줄 key) → 맨 왼쪽 카드 번호. 뒤로 가기로 같은 기록에 돌아오면 이어지고, 홈을 새로 누르면 새 기록이라 처음부터 */
const rowPositions = new Map<string, number>()
/** 마지막으로 잰 줄 너비 (모든 줄이 같은 너비) */
let lastWidth = 0
/**
 * 줄 key → 실제로 그려진 높이. 화면 밖 줄은 CSS(content-visibility)로 그리기를 미루고 임시 높이로 자리만 잡는데,
 * 임시 높이가 실제와 다르면 뒤로 와서 맞춘 스크롤이 줄이 그려질 때마다 밀린다 (휴대폰은 줄이 낮아 차이가 컸다).
 * 한 번 그려진 줄은 그 높이를 기억해 두고 다음부터 자리 잡을 때 쓴다.
 */
const rowHeights = new Map<string, number>()
/** 카드 최소 너비: 좁은 화면에서는 작게 해서 한 화면에 3장 이상, 아주 넓은 화면에서는 조금 크게 */
const minCard = (width: number) => (width < 600 ? 104 : width < 1600 ? 150 : 180)

/**
 * 홈의 가로 줄. 화살표를 누르면 카드가 한 칸씩 미끄러지고, 끌면(터치 · 마우스) 그만큼 여러 칸 이동해
 * 카드 위치에 멈춘다. 가로 휠 · 트랙패드 스크롤은 쓰지 않는다 (브라우저 뒤로 · 앞으로 가기 제스처와 겹친다). 첫 카드 · 마지막 카드를 넘어서는 밀리지 않는다. 오른쪽 위 막대는 전체 중 지금 보이는 구간.
 * 카드에 마우스를 올리면 평점 · 상위 % · 장르가 포스터 위에 뜬다.
 */
export function Row({ row }: { row: HomeRow }) {
  const viewport = useRef<HTMLDivElement>(null)
  const section = useRef<HTMLElement>(null)
  useLayoutEffect(() => {
    const el = section.current
    if (!el) return
    const observer = new ResizeObserver(() => {
      // 실제로 그려졌을 때만 기억한다 (그리기를 미룬 줄은 안쪽 내용 높이가 0)
      if (el.querySelector('.row-track')?.getBoundingClientRect().height) rowHeights.set(row.key, Math.round(el.getBoundingClientRect().height))
    })
    observer.observe(el)
    return () => observer.disconnect()
  }, [row.key])
  // 처음 그릴 때부터 실제 너비로 카드 크기를 정한다 (0으로 시작하면 너비를 잰 뒤 줄 높이가 바뀌어, 뒤로 와서 맞춘 스크롤이 밀린다)
  const [width, setWidth] = useState(lastWidth)
  /** 화면 맨 왼쪽에 보이는 카드 번호. 상세에 갔다가 뒤로 오면 그 자리로 돌아오게 줄마다 기억해 둔다 */
  const memoryKey = `${useLocation().key}:${row.key}`
  const [start, setStartState] = useState(() => rowPositions.get(memoryKey) ?? 0)
  /**
   * 미끄러지는 움직임은 사용자가 넘길 때만 보여 준다. 뒤로 와서 위치를 되찾을 때 · 홈을 다시 눌러 처음으로 돌아갈 때 ·
   * 화면 크기가 바뀔 때는 움직임 없이 바로 그 자리에 놓는다 (안 그러면 줄마다 제자리를 찾아 미끄러진다)
   */
  const [animate, setAnimate] = useState(false)
  const setStart = (next: number) => {
    rowPositions.set(memoryKey, next)
    setAnimate(true)
    setStartState(next)
  }
  // 홈에서 홈을 다시 누르면 화면은 그대로 남고 기록만 새로 생기므로, 그 기록에 맞는 위치(처음)로 맞춘다
  const [shownKey, setShownKey] = useState(memoryKey)
  if (shownKey !== memoryKey) {
    setShownKey(memoryKey)
    setAnimate(false)
    setStartState(rowPositions.get(memoryKey) ?? 0)
  }
  const [drag, setDrag] = useState<{ startX: number; dx: number } | null>(null)
  const moved = useRef(false)

  useLayoutEffect(() => {
    const el = viewport.current
    if (!el) return
    const observer = new ResizeObserver(([entry]) => {
      setAnimate(false)
      lastWidth = entry.contentRect.width
      setWidth(entry.contentRect.width)
    })
    observer.observe(el)
    lastWidth = el.clientWidth
    setWidth(el.clientWidth)
    return () => observer.disconnect()
  }, [])

  // TOP 10 줄은 카드로 보여 줄 수 없는 순위에 빈 카드를 끼워 1~10위 자리를 지킨다
  const entries: ({ t: TitleCard; i: number; rank: number } | { miss: MissingEntry; rank: number })[] = [
    ...row.items.map((t, i) => ({ t, i, rank: row.ranks?.[i] ?? i + 1 })),
    ...(row.missing ?? []).map((miss) => ({ miss, rank: miss.rank })),
  ].sort((a, b) => a.rank - b.rank)
  const count = entries.length

  // 아주 넓은 화면에서 작품 수(TOP 10)보다 칸이 많으면 오른쪽이 비므로, 그때는 카드를 키워 줄을 채운다
  // 작품이 화면 칸 수보다 적으면 폭을 채우도록 카드를 키우되(TOP10 9편 등), 최소 크기의 MAX_GROW배까지만.
  // 그보다 적으면(1~2편뿐인 줄) 그 크기로 왼쪽부터 채운다 — 작품 수로만 나누면 카드가 화면만큼 커진다
  const slots = Math.max(2, Math.floor((width + GAP) / (minCard(width) + GAP)))
  const fewest = Math.min(slots, Math.ceil((width + GAP) / (minCard(width) * MAX_GROW + GAP)))
  const columns = Math.max(fewest, Math.min(slots, count))
  const perPage = Math.min(columns, count)
  const cardWidth = width > 0 ? (width - GAP * (columns - 1)) / columns : minCard(width)
  const step = cardWidth + GAP
  const maxStart = Math.max(0, count - perPage)
  const current = Math.min(start, maxStart)

  // 화면이 넓어져 칸이 늘면 start가 maxStart보다 클 수 있다 → 보여 줄 때는 current(잘라 낸 값)를 쓰므로 따로 맞추지 않는다

  const go = (next: number) => setStart(Math.max(0, Math.min(maxStart, next)))
  const offset = -current * step + (drag?.dx ?? 0)
  const top10 = row.kind === 'TOP10'
  const marks = useMarks()
  const canHover = useCanHover()
  const { byId: providerById } = useProviders()

  /** 끌기가 끝났을 때: 움직인 거리만큼 여러 칸 이동하고 가장 가까운 카드에 멈춘다. 1/4칸만 움직여도 한 칸은 넘어간다 */
  const settle = (dx: number) => {
    const cards = dx / step
    const n = Math.abs(cards) < 0.25 ? 0 : Math.sign(cards) * Math.max(1, Math.round(Math.abs(cards)))
    go(current - n)
    setDrag(null)
  }
  /** 첫 카드 · 마지막 카드를 넘어서는 움직이지 않는다 */
  const damp = (dx: number) => Math.max(-(maxStart - current) * step, Math.min(current * step, dx))

  const onPointerDown = (e: React.PointerEvent) => {
    if (e.pointerType === 'mouse' && e.button !== 0) return
    moved.current = false
    setDrag({ startX: e.clientX, dx: 0 })
  }
  const onPointerMove = (e: React.PointerEvent) => {
    if (!drag) return
    const dx = e.clientX - drag.startX
    if (Math.abs(dx) > 6 && !moved.current) {
      moved.current = true
      ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
    }
    setDrag({ ...drag, dx: damp(dx) })
  }
  const onPointerUp = () => {
    if (drag) settle(drag.dx)
  }

  return (
    <section className="row" ref={section} aria-labelledby={`row-${row.key}`}
      style={rowHeights.has(row.key) ? { containIntrinsicSize: `auto ${rowHeights.get(row.key)}px` } : undefined}>
      <header className="row-head">
        <h2 id={`row-${row.key}`}>{row.title}</h2>
        {row.subtitle && <span className="muted">{row.subtitle}</span>}
        {maxStart > 0 && (
          <span className="row-progress" aria-hidden>
            <span
              style={{
                width: `${(perPage / count) * 100}%`,
                left: `${(current / count) * 100}%`,
              }}
            />
          </span>
        )}
      </header>
      <div className="row-body">
        {current > 0 && (
          <button className="row-arrow left" onClick={() => go(current - 1)} aria-label={`${row.title} 이전`}><ChevronLeft size={36} aria-hidden /></button>
        )}
        <div
          className="row-viewport"
          ref={viewport}
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerUp}
          onPointerCancel={onPointerUp}
          onClickCapture={(e) => {
            // 드래그로 넘긴 경우 카드 클릭으로 처리하지 않는다
            if (moved.current) {
              e.preventDefault()
              e.stopPropagation()
              moved.current = false
            }
          }}
        >
          <ol
            className={`row-track${drag || !animate ? ' dragging' : ''}`}
            style={{ transform: `translate3d(${offset}px, 0, 0)`, gap: GAP }}
          >
            {entries.map((entry, i) => {
              const rank = entry.rank
              if ('miss' in entry) {
                return (
                  <li key={`miss-${rank}`} className={`row-missing${i < current || i >= current + perPage ? ' outside' : ''}`} style={{ width: cardWidth }}>
                    <div className="row-card" title={`${entry.miss.showTitle} · ${entry.miss.reason}`}>
                      <span className="row-poster">
                        <span className="row-missing-art" aria-hidden>
                          <span className="row-missing-name" lang="en">{entry.miss.showTitle}</span>
                          <span className="row-missing-reason">{entry.miss.reason}</span>
                        </span>
                        <span className={`rank${rank >= 10 ? ' wide' : ''}`} aria-hidden>{rank}</span>
                      </span>
                      <span className="row-title" lang="en">
                        <span className="sr-only">{rank}위 </span>
                        {entry.miss.showTitle}
                      </span>
                      <span className="row-meta muted">
                        <Info className="reason-icon" size={11} aria-hidden />
                        {entry.miss.status}
                        <span className="sr-only"> · {entry.miss.reason}</span>
                      </span>
                    </div>
                  </li>
                )
              }
              const { t } = entry
              const season = row.seasons?.[entry.i]
              const visible = i >= current && i < current + perPage
              const name = t.titleKo ?? t.originalTitle ?? ''
              return (
                <li
                  key={`${t.id}-${rank}`}
                  className={[marks.disliked.has(t.id) && 'is-disliked', !visible && 'outside'].filter(Boolean).join(' ') || undefined}
                  style={{ width: cardWidth }}
                  onFocus={() => {
                    // 키보드로 화면 밖 카드에 가면 그 카드가 보이도록 당긴다
                    if (i < current) go(i)
                    else if (i >= current + perPage) go(i - perPage + 1)
                  }}
                >
                  <Link
                    to={`/title/${t.id}`}
                    className="row-card"
                    title={t.titleKo ?? t.originalTitle ?? undefined}
                    tabIndex={visible ? 0 : -1}
                    draggable={false}
                    {...(canHover ? {} : longPress(() => openMarkSheet(t)))}
                  >
                    <span className="row-poster">
                      {top10 && <span className={`rank${rank >= 10 ? ' wide' : ''}`} aria-hidden>{rank}</span>}
                      {season && <span className="row-season" aria-hidden>{season}</span>}
                      {!canHover && <MarkBadges liked={marks.liked.has(t.id)} watched={marks.watched.has(t.id)} />}
                      {t.posterPath && (
                        <img src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" loading="lazy" draggable={false} />
                      )}
                      <span className="row-hover" aria-hidden>
                        <span className="row-hover-scores">
                          {trustedScore(t.tmdbScore, t.tmdbVotes) != null && <span><b>TMDB</b> {t.tmdbScore!.toFixed(1)}</span>}
                          {trustedScore(t.imdbScore, t.imdbVotes) != null && <span><b>IMDb</b> {t.imdbScore!.toFixed(1)}</span>}
                        </span>
                        {t.genres.length > 0 && <span className="row-hover-genres">{t.genres.slice(0, 3).join(' · ')}</span>}
                        {t.providerIds.length > 0 && (
                          <span className="row-hover-providers">
                            {t.providerIds.slice(0, 4).map((id) => {
                              const p = providerById.get(id)
                              return p ? <ProviderLogo key={id} id={id} name={p.name} logoPath={p.logoPath} /> : null
                            })}
                          </span>
                        )}
                      </span>
                    </span>
                    <span className="row-title">
                      {top10 && <span className="sr-only">{rank}위 </span>}
                      {t.titleKo ?? t.originalTitle}
                      {season && <span className="sr-only"> {season}</span>}
                    </span>
                    {row.reasons?.[entry.i] ? (
                      <span className="row-reason" title={row.reasons[entry.i] ?? undefined}>
                        {row.reasonIcon === 'heart' && (
                          <><Heart className="reason-icon" size={11} fill="currentColor" aria-hidden /><span className="sr-only">좋아요한 </span></>
                        )}
                        {row.reasons[entry.i]}
                      </span>
                    ) : (
                      <span className="row-meta muted">
                        {t.releaseDate?.slice(0, 4)}
                        <QualityBadge pct={t.qualityPct} prefix=" · " />
                      </span>
                    )}
                  </Link>
                  {canHover && <CardMarks id={t.id} name={name} focusable={visible} />}
                </li>
              )
            })}
          </ol>
        </div>
        {current < maxStart && (
          <button className="row-arrow right" onClick={() => go(current + 1)} aria-label={`${row.title} 다음`}><ChevronRight size={36} aria-hidden /></button>
        )}
      </div>
    </section>
  )
}
