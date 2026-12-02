import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { TMDB_IMAGE, type HomeRow } from '../api/client'
import { QualityBadge } from './TitleCardView'

const GAP = 12
/** 카드 최소 너비: 좁은 화면에서는 작게 해서 한 화면에 3장 이상, 아주 넓은 화면에서는 조금 크게 */
const minCard = (width: number) => (width < 600 ? 104 : width < 1600 ? 150 : 180)

/**
 * 홈의 가로 줄. 화살표를 누르면 카드가 한 칸씩 미끄러지고, 끌거나 가로로 스크롤하면 그만큼 여러 칸 이동해
 * 카드 위치에 멈춘다. 첫 카드 · 마지막 카드를 넘어서는 밀리지 않는다. 오른쪽 위 막대는 전체 중 지금 보이는 구간.
 * 카드에 마우스를 올리면 평점 · 상위 % · 장르가 포스터 위에 뜬다.
 */
export function Row({ row }: { row: HomeRow }) {
  const viewport = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(0)
  /** 화면 맨 왼쪽에 보이는 카드 번호 */
  const [start, setStart] = useState(0)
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

  // 아주 넓은 화면에서 작품 수(TOP 10)보다 칸이 많으면 오른쪽이 비므로, 그때는 카드를 키워 줄을 채운다
  const perPage = Math.max(2, Math.min(row.items.length, Math.floor((width + GAP) / (minCard(width) + GAP))))
  const cardWidth = width > 0 ? (width - GAP * (perPage - 1)) / perPage : minCard(width)
  const step = cardWidth + GAP
  const maxStart = Math.max(0, row.items.length - perPage)
  const current = Math.min(start, maxStart)

  useEffect(() => {
    if (start > maxStart) setStart(maxStart)
  }, [start, maxStart])

  const go = (next: number) => setStart(Math.max(0, Math.min(maxStart, next)))
  const offset = -current * step + (drag?.dx ?? 0)
  const top10 = row.kind === 'TOP10'

  /** 끌기 · 가로 스크롤이 끝났을 때: 움직인 거리만큼 여러 칸 이동하고 가장 가까운 카드에 멈춘다. 1/4칸만 움직여도 한 칸은 넘어간다 */
  const settle = (dx: number) => {
    const cards = dx / step
    const n = Math.abs(cards) < 0.25 ? 0 : Math.sign(cards) * Math.max(1, Math.round(Math.abs(cards)))
    go(current - n)
    setDrag(null)
  }
  /** 첫 카드 · 마지막 카드를 넘어서는 움직이지 않는다 */
  const damp = (dx: number) => Math.max(-(maxStart - current) * step, Math.min(current * step, dx))

  // 가로 스크롤(트랙패드 좌우 쓸기, Shift + 휠). 브라우저 '뒤로 가기' 제스처를 막으려면 passive가 아닌 리스너가 필요하다
  const latest = useRef({ settle, damp })
  latest.current = { settle, damp }
  const wheel = useRef({ acc: 0, timer: 0 })
  useEffect(() => {
    const el = viewport.current
    if (!el) return
    const state = wheel.current
    const onWheel = (e: WheelEvent) => {
      const horizontal = Math.abs(e.deltaX) > Math.abs(e.deltaY)
      const delta = horizontal ? e.deltaX : e.shiftKey ? e.deltaY : 0
      if (!delta) return // 위아래 휠은 페이지 스크롤
      e.preventDefault()
      // 끝에 닿은 뒤 더 민 양은 쌓지 않는다 (반대로 돌아올 때 바로 움직이도록)
      state.acc = -latest.current.damp(-(state.acc + (e.deltaMode === 1 ? delta * 40 : delta)))
      setDrag({ startX: 0, dx: -state.acc })
      window.clearTimeout(state.timer)
      state.timer = window.setTimeout(() => {
        latest.current.settle(-state.acc)
        state.acc = 0
      }, 140)
    }
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => {
      el.removeEventListener('wheel', onWheel)
      window.clearTimeout(state.timer)
    }
  }, [])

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
    <section className="row" aria-labelledby={`row-${row.key}`}>
      <header className="row-head">
        <h2 id={`row-${row.key}`}>{row.title}</h2>
        {row.subtitle && <span className="muted">{row.subtitle}</span>}
        {maxStart > 0 && (
          <span className="row-progress" aria-hidden>
            <span
              style={{
                width: `${(perPage / row.items.length) * 100}%`,
                left: `${(current / row.items.length) * 100}%`,
              }}
            />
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
              const visible = i >= current && i < current + perPage
              return (
                <li
                  key={t.id}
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
                  >
                    <span className="row-poster">
                      {top10 && <span className="rank" aria-hidden>{rank}</span>}
                      {t.posterPath && (
                        <img src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" loading="lazy" draggable={false} />
                      )}
                      <span className="row-hover" aria-hidden>
                        <span className="row-hover-scores">
                          {t.tmdbScore != null && <span><b>TMDB</b> {t.tmdbScore.toFixed(1)}</span>}
                          {t.imdbScore != null && <span><b>IMDb</b> {t.imdbScore.toFixed(1)}</span>}
                        </span>
                        {t.qualityPct != null && (
                          <span className="row-hover-quality">상위 {Math.max(1, Math.round((1 - t.qualityPct) * 100))}%</span>
                        )}
                        {t.genres.length > 0 && <span className="row-hover-genres">{t.genres.slice(0, 3).join(' · ')}</span>}
                      </span>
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
        {current < maxStart && (
          <button className="row-arrow right" onClick={() => go(current + 1)} aria-label={`${row.title} 다음`}>›</button>
        )}
      </div>
    </section>
  )
}
