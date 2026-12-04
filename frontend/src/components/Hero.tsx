import { useQuery } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight, Pause, Play } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { api, TMDB_IMAGE } from '../api/client'
import { QualityBadge } from './TitleCardView'
import { useProviders } from './useProviders'
import { ProviderLogo } from './ProviderLogo'

const INTERVAL = 8000

/**
 * 홈 맨 위 대표 작품. 큰 배경 이미지 위에 제목 · 한줄평(없으면 줄거리) · 볼 수 있는 OTT.
 * 8초마다 다음 작품으로 넘어가고, 마우스를 올리거나 키보드로 들어오면 멈춘다. 움직임 줄이기 설정이면 자동으로 넘기지 않는다.
 * 손으로도 넘길 수 있다: PC는 양옆 화살표, 휴대폰은 좌우로 밀기. 마지막 다음은 처음으로 돈다.
 * 휴대폰에서는 배경이 잘리지 않게 이미지를 카드로 온전히 보여 주고, 양옆에 이전 · 다음 카드가 흐리게 걸쳐 보인다 (눌러도 넘어감).
 */
export function Hero() {
  const featured = useQuery({ queryKey: ['featured'], queryFn: api.featured, staleTime: 10 * 60_000 })
  const { byId } = useProviders()
  const [index, setIndex] = useState(0)
  const [hovered, setHovered] = useState(false)
  const [paused, setPaused] = useState(() => window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  const [dx, setDx] = useState<number | null>(null)
  const touch = useRef<{ x: number; y: number; dx: number; horizontal: boolean | null } | null>(null)
  const items = featured.data ?? []

  useEffect(() => {
    if (paused || hovered || dx !== null || items.length < 2) return
    const t = window.setTimeout(() => setIndex((i) => (i + 1) % items.length), INTERVAL)
    return () => window.clearTimeout(t)
  }, [index, paused, hovered, dx, items.length])

  if (items.length === 0) return null
  const n = items.length
  const current = Math.min(index, n - 1)
  const go = (delta: number) => setIndex((current + delta + n) % n)
  /** 지금 작품 기준 위치: 0 = 가운데, -1 · 1 = 양옆 (처음과 끝이 이어져 있다) */
  const rel = (i: number) => {
    const d = (((i - current) % n) + n) % n
    return d > n / 2 ? d - n : d
  }

  const onTouchStart = (e: React.TouchEvent) => {
    if (n < 2) return
    touch.current = { x: e.touches[0].clientX, y: e.touches[0].clientY, dx: 0, horizontal: null }
  }
  const onTouchMove = (e: React.TouchEvent) => {
    const t = touch.current
    if (!t) return
    const mx = e.touches[0].clientX - t.x
    const my = e.touches[0].clientY - t.y
    if (t.horizontal === null && Math.abs(mx) + Math.abs(my) > 8) t.horizontal = Math.abs(mx) > Math.abs(my)
    if (t.horizontal) {
      t.dx = mx
      setDx(mx)
    }
  }
  const onTouchEnd = () => {
    // 상태(dx)는 아직 다시 그리기 전일 수 있어, 손가락 기록에서 읽는다
    const moved = touch.current?.horizontal ? touch.current.dx : 0
    if (Math.abs(moved) > 40) go(moved < 0 ? 1 : -1)
    touch.current = null
    setDx(null)
  }

  return (
    <section
      className="hero"
      aria-roledescription="carousel"
      aria-label="대표 작품"
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
      onFocus={() => setHovered(true)}
      onBlur={() => setHovered(false)}
    >
      <div
        className={`hero-stage${dx !== null ? ' dragging' : ''}`}
        style={{ '--dx': `${dx ?? 0}px` } as React.CSSProperties}
        onTouchStart={onTouchStart}
        onTouchMove={onTouchMove}
        onTouchEnd={onTouchEnd}
        onTouchCancel={onTouchEnd}
      >
      {items.map((f, i) => {
        const t = f.title
        const name = t.titleKo ?? t.originalTitle
        const text = f.oneLiner ?? f.overview
        const r = rel(i)
        return (
          <article
            key={t.id}
            className={`hero-slide${i === current ? ' on' : Math.abs(r) === 1 ? ' side' : ''}`}
            style={{ '--rel': r } as React.CSSProperties}
            onClick={r !== 0 && Math.abs(r) === 1 ? () => go(r) : undefined}
            aria-hidden={i !== current}
            aria-roledescription="slide"
            aria-label={`${i + 1} / ${items.length}: ${name}`}
          >
            <img className="hero-bg" src={`${TMDB_IMAGE}/w1280${f.backdropPath}`} alt="" loading={i === 0 ? 'eager' : 'lazy'} />
            <div className="hero-content">
              <span className="hero-label">{f.label}</span>
              <h2>{name}</h2>
              <p className="hero-meta">
                {[t.type === 'MOVIE' ? '영화' : '드라마', t.releaseDate?.slice(0, 4), t.genres.slice(0, 3).join(' · ')].filter(Boolean).join(' · ')}
                <QualityBadge pct={t.qualityPct} prefix=" · " />
              </p>
              <p className={`hero-text${f.oneLiner ? ' quote' : ''}`}>{f.oneLiner ? `“${text}”` : text}</p>
              <div className="hero-actions">
                <Link to={`/title/${t.id}`} className="hero-button" tabIndex={i === current ? 0 : -1}>
                  자세히 보기 <ChevronRight size={18} aria-hidden />
                </Link>
                <span className="hero-providers">
                  {t.providerIds.map((id) => {
                    const p = byId.get(id)
                    return p ? <ProviderLogo key={id} id={id} name={p.name} logoPath={p.logoPath} /> : null
                  })}
                </span>
              </div>
            </div>
          </article>
        )
      })}
      </div>
      {n > 1 && (
        <>
          <button className="hero-arrow left" onClick={() => go(-1)} aria-label="이전 작품"><ChevronLeft size={32} aria-hidden /></button>
          <button className="hero-arrow right" onClick={() => go(1)} aria-label="다음 작품"><ChevronRight size={32} aria-hidden /></button>
        </>
      )}
      {items.length > 1 && (
        <div className="hero-controls">
          {items.map((f, i) => (
            <button
              key={f.title.id}
              className={`hero-dot${i === current ? ' on' : ''}`}
              aria-label={`${i + 1}번째 작품: ${f.title.titleKo ?? f.title.originalTitle}`}
              aria-current={i === current}
              onClick={() => setIndex(i)}
            >
              <span style={i === current && !paused && !hovered && dx === null ? { animationDuration: `${INTERVAL}ms` } : undefined} />
            </button>
          ))}
          <button className="hero-pause" onClick={() => setPaused((p) => !p)} aria-label={paused ? '자동 넘김 켜기' : '자동 넘김 멈추기'}>
            {paused ? <Play size={14} aria-hidden /> : <Pause size={14} aria-hidden />}
          </button>
        </div>
      )}
    </section>
  )
}
