import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { TMDB_IMAGE, type HomeRow } from '../api/client'
import { QualityBadge } from './TitleCardView'

const GAP = 12
/** 카드 최소 너비: 좁은 화면에서는 작게 해서 한 화면에 3장 이상 */
const minCard = (width: number) => (width < 600 ? 104 : 150)

/**
 * 홈의 가로 줄. 스크롤 대신 한 화면(페이지) 단위로 미끄러지듯 넘어간다.
 * 좌우 화살표 · 스와이프(드래그) · 키보드 포커스 이동으로 넘기고, 오른쪽 위 막대로 몇 번째 화면인지 보여준다.
 */
export function Row({ row }: { row: HomeRow }) {
  const viewport = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(0)
  const [page, setPage] = useState(0)
  const [drag, setDrag] = useState<{ startX: number; dx: number } | null>(null)
  const moved = useRef(false)

  useLayoutEffect(() => {
    const el = viewport.current
    if (!el) return
    const observer = new ResizeObserver(([entry]) => setWidth(entry.contentRect.width))
    observer.observe(el)
    setWidth(el.clientWidth)
    return () => observer.disconnect()
  }, [])

  const perPage = Math.max(2, Math.floor((width + GAP) / (minCard(width) + GAP)))
  const cardWidth = width > 0 ? (width - GAP * (perPage - 1)) / perPage : minCard(width)
  const pages = Math.max(1, Math.ceil(row.items.length / perPage))
  const current = Math.min(page, pages - 1)

  useEffect(() => {
    if (page > pages - 1) setPage(pages - 1)
  }, [page, pages])

  const go = (next: number) => setPage(Math.max(0, Math.min(pages - 1, next)))
  const offset = -current * (width + GAP) + (drag?.dx ?? 0)
  const top10 = row.kind === 'TOP10'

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
    // 처음 · 마지막 화면에서는 끝에 닿은 느낌만 나도록 덜 움직인다
    const edge = (current === 0 && dx > 0) || (current === pages - 1 && dx < 0)
    setDrag({ ...drag, dx: edge ? dx / 4 : dx })
  }
  const onPointerUp = () => {
    if (!drag) return
    const threshold = Math.min(80, width / 6)
    if (drag.dx < -threshold) go(current + 1)
    else if (drag.dx > threshold) go(current - 1)
    setDrag(null)
  }

  return (
    <section className="row" aria-labelledby={`row-${row.key}`}>
      <header className="row-head">
        <h2 id={`row-${row.key}`}>{row.title}</h2>
        {row.subtitle && <span className="muted">{row.subtitle}</span>}
        {pages > 1 && (
          <span className="row-pages" aria-hidden>
            {Array.from({ length: pages }, (_, i) => (
              <span key={i} className={i === current ? 'on' : undefined} />
            ))}
          </span>
        )}
      </header>
      <div className="row-body">
        {current > 0 && (
          <button className="row-arrow left" onClick={() => go(current - 1)} aria-label={`${row.title} 이전`}>‹</button>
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
            className={`row-track${drag ? ' dragging' : ''}`}
            style={{ transform: `translate3d(${offset}px, 0, 0)`, gap: GAP }}
          >
            {row.items.map((t, i) => {
              const rank = row.ranks?.[i] ?? i + 1
              const visible = Math.floor(i / perPage) === current
              return (
                <li key={t.id} style={{ width: cardWidth }} onFocus={() => go(Math.floor(i / perPage))}>
                  <Link
                    to={`/title/${t.id}`}
                    className="row-card"
                    title={t.titleKo ?? t.originalTitle ?? undefined}
                    tabIndex={visible ? 0 : -1}
                    draggable={false}
                  >
                    <span className="row-poster">
                      {top10 && <span className="rank" aria-hidden>{rank}</span>}
                      {t.posterPath && <img src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" loading="lazy" draggable={false} />}
                    </span>
                    <span className="row-title">
                      {top10 && <span className="sr-only">{rank}위 </span>}
                      {t.titleKo ?? t.originalTitle}
                    </span>
                    <span className="row-meta muted">
                      {t.releaseDate?.slice(0, 4)}
                      {t.qualityPct != null && <> · <QualityBadge pct={t.qualityPct} /></>}
                    </span>
                  </Link>
                </li>
              )
            })}
          </ol>
        </div>
        {current < pages - 1 && (
          <button className="row-arrow right" onClick={() => go(current + 1)} aria-label={`${row.title} 다음`}>›</button>
        )}
      </div>
    </section>
  )
}
