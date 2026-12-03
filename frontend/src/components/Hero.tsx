import { useQuery } from '@tanstack/react-query'
import { ChevronRight, Pause, Play } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { api, TMDB_IMAGE } from '../api/client'
import { QualityBadge } from './TitleCardView'
import { useProviders } from './useProviders'
import { ProviderLogo } from './ProviderLogo'

const INTERVAL = 8000

/**
 * 홈 맨 위 대표 작품. 큰 배경 이미지 위에 제목 · 한줄평(없으면 줄거리) · 볼 수 있는 OTT.
 * 8초마다 다음 작품으로 넘어가고, 마우스를 올리거나 키보드로 들어오면 멈춘다. 움직임 줄이기 설정이면 자동으로 넘기지 않는다.
 */
export function Hero() {
  const featured = useQuery({ queryKey: ['featured'], queryFn: api.featured, staleTime: 10 * 60_000 })
  const { byId } = useProviders()
  const [index, setIndex] = useState(0)
  const [hovered, setHovered] = useState(false)
  const [paused, setPaused] = useState(() => window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  const items = featured.data ?? []

  useEffect(() => {
    if (paused || hovered || items.length < 2) return
    const t = window.setTimeout(() => setIndex((i) => (i + 1) % items.length), INTERVAL)
    return () => window.clearTimeout(t)
  }, [index, paused, hovered, items.length])

  if (items.length === 0) return null
  const current = Math.min(index, items.length - 1)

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
      {items.map((f, i) => {
        const t = f.title
        const name = t.titleKo ?? t.originalTitle
        const text = f.oneLiner ?? f.overview
        return (
          <article
            key={t.id}
            className={`hero-slide${i === current ? ' on' : ''}`}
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
              <span style={i === current && !paused && !hovered ? { animationDuration: `${INTERVAL}ms` } : undefined} />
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
