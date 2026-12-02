import { useRef } from 'react'
import { Link } from 'react-router'
import { TMDB_IMAGE, type HomeRow } from '../api/client'
import { QualityBadge } from './TitleCardView'

/** 홈의 가로 줄. 터치 · 트랙패드로 넘기고, 데스크톱에서는 좌우 버튼으로 한 화면씩 넘긴다. */
export function Row({ row }: { row: HomeRow }) {
  const scroller = useRef<HTMLOListElement>(null)
  const page = (dir: 1 | -1) => {
    const el = scroller.current
    if (el) el.scrollBy({ left: dir * el.clientWidth * 0.9, behavior: 'smooth' })
  }
  const top10 = row.kind === 'TOP10'
  return (
    <section className="row" aria-labelledby={`row-${row.key}`}>
      <header className="row-head">
        <h2 id={`row-${row.key}`}>{row.title}</h2>
        {row.subtitle && <span className="muted">{row.subtitle}</span>}
      </header>
      <div className="row-body">
        <button className="row-arrow left" onClick={() => page(-1)} aria-label={`${row.title} 이전`}>‹</button>
        <ol className={`row-items${top10 ? ' top10' : ''}`} ref={scroller}>
          {row.items.map((t, i) => (
            <li key={t.id}>
              <Link to={`/title/${t.id}`} className="row-card" title={t.titleKo ?? t.originalTitle ?? undefined}>
                <span className="row-poster">
                  {top10 && <span className="rank" aria-hidden>{row.ranks?.[i] ?? i + 1}</span>}
                  {t.posterPath && <img src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" loading="lazy" />}
                </span>
                <span className="row-title">
                  {top10 && <span className="sr-only">{row.ranks?.[i] ?? i + 1}위 </span>}
                  {t.titleKo ?? t.originalTitle}
                </span>
                <span className="row-meta muted">
                  {t.releaseDate?.slice(0, 4)}
                  {t.qualityPct != null && <> · <QualityBadge pct={t.qualityPct} /></>}
                </span>
              </Link>
            </li>
          ))}
        </ol>
        <button className="row-arrow right" onClick={() => page(1)} aria-label={`${row.title} 다음`}>›</button>
      </div>
    </section>
  )
}
