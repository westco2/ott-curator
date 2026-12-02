import { useState } from 'react'
import type { Season } from '../api/client'

/**
 * 시즌별 평점 추이 (꺾은선 + 점). 시즌은 시간 순서라 선으로 잇고, 평점 차이가 작아(7.3 vs 8.2)
 * 막대 대신 축을 좁힌 선 차트로 그린다. 계열 2개: IMDb(에피소드 평균), TMDB(시즌 점수, 없을 수 있음).
 * 색만으로 구분하지 않도록 범례 + 선 끝 이름 + 점 모양(원/사각)을 함께 쓰고, 표 보기를 둔다.
 */
const W = 640
const H = 220
const PAD = { top: 24, right: 64, bottom: 32, left: 36 }

type Key = 'imdbScore' | 'tmdbScore'
const SERIES: { key: Key; label: string; className: string; shape: 'circle' | 'square' }[] = [
  { key: 'imdbScore', label: 'IMDb', className: 's1', shape: 'circle' },
  { key: 'tmdbScore', label: 'TMDB', className: 's2', shape: 'square' },
]

export function SeasonChart({ seasons }: { seasons: Season[] }) {
  const data = seasons.filter((s) => s.seasonNumber > 0 && (s.imdbScore != null || s.tmdbScore != null))
  const [hover, setHover] = useState<number | null>(null)
  const [showTable, setShowTable] = useState(false)
  if (data.length < 2) return null

  const values = data.flatMap((s) => [s.imdbScore, s.tmdbScore]).filter((v): v is number => v != null)
  const lo = Math.max(0, Math.floor(Math.min(...values) - 0.5))
  const hi = Math.min(10, Math.ceil(Math.max(...values) + 0.3))
  const x = (i: number) => PAD.left + (data.length === 1 ? 0 : (i * (W - PAD.left - PAD.right)) / (data.length - 1))
  const y = (v: number) => PAD.top + ((hi - v) * (H - PAD.top - PAD.bottom)) / (hi - lo)
  const ticks = Array.from({ length: hi - lo + 1 }, (_, i) => lo + i)
  const present = SERIES.filter((s) => data.some((d) => d[s.key] != null))

  /** 값이 없는 시즌에서는 선을 끊는다 */
  const path = (key: Key) =>
    data
      .map((d, i) => (d[key] == null ? null : `${i === 0 || data[i - 1][key] == null ? 'M' : 'L'}${x(i)},${y(d[key]!)}`))
      .filter(Boolean)
      .join(' ')

  const lastIndex = (key: Key) => data.map((d) => d[key]).findLastIndex((v) => v != null)

  /** 선 끝 이름표: 두 값이 가까우면 겹치지 않게 위아래로 벌린다 */
  const endLabels = present
    .filter((s) => lastIndex(s.key) >= 0)
    .map((s) => ({ ...s, x: x(lastIndex(s.key)) + 10, y: y(data[lastIndex(s.key)][s.key]!) }))
    .sort((a, b) => a.y - b.y)
  for (let i = 1; i < endLabels.length; i++) {
    const gap = endLabels[i].y - endLabels[i - 1].y
    if (gap < 14) {
      endLabels[i - 1].y -= (14 - gap) / 2
      endLabels[i].y += (14 - gap) / 2
    }
  }

  return (
    <figure className="season-chart">
      <figcaption>
        <span className="legend">
          {present.map((s) => (
            <span key={s.key} className={`legend-item ${s.className}`}>
              <span className={`legend-mark ${s.shape}`} aria-hidden /> {s.label}
            </span>
          ))}
        </span>
        <button className="link-button" onClick={() => setShowTable((v) => !v)}>
          {showTable ? '차트로 보기' : '표로 보기'}
        </button>
      </figcaption>

      {showTable ? (
        <table className="season-table">
          <thead>
            <tr><th>시즌</th><th>방영</th><th>회차</th><th>IMDb (평가 회차 · 투표)</th><th>TMDB</th></tr>
          </thead>
          <tbody>
            {data.map((s) => (
              <tr key={s.seasonNumber}>
                <td>{s.seasonNumber}</td>
                <td>{s.airDate?.slice(0, 7) ?? '-'}</td>
                <td>{s.episodeCount ?? '-'}</td>
                <td>{s.imdbScore != null ? `${s.imdbScore.toFixed(2)} (${s.imdbRatedEpisodes}회 · ${s.imdbVotes?.toLocaleString()}표)` : '-'}</td>
                <td>{s.tmdbScore?.toFixed(1) ?? '-'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : (
        <div className="chart-wrap">
          <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label="시즌별 평점 추이" onMouseLeave={() => setHover(null)}>
            {ticks.map((t) => (
              <g key={t}>
                <line className="gridline" x1={PAD.left} x2={W - PAD.right} y1={y(t)} y2={y(t)} />
                <text className="axis" x={PAD.left - 8} y={y(t)} dy="0.32em" textAnchor="end">{t}</text>
              </g>
            ))}
            {data.map((d, i) => (
              <text key={d.seasonNumber} className="axis" x={x(i)} y={H - PAD.bottom + 18} textAnchor="middle">
                S{d.seasonNumber}
              </text>
            ))}
            {hover != null && <line className="crosshair" x1={x(hover)} x2={x(hover)} y1={PAD.top} y2={H - PAD.bottom} />}
            {present.map((s) => (
              <g key={s.key} className={s.className}>
                <path className="line" d={path(s.key)} />
                {data.map((d, i) =>
                  d[s.key] == null ? null : s.shape === 'circle' ? (
                    <circle key={i} className="dot" cx={x(i)} cy={y(d[s.key]!)} r={hover === i ? 6 : 4.5} />
                  ) : (
                    <rect key={i} className="dot" x={x(i) - 4.5} y={y(d[s.key]!) - 4.5} width={9} height={9} rx={2} />
                  ),
                )}
              </g>
            ))}
            {endLabels.map((l) => (
              <text key={l.key} className="end-label" x={l.x} y={l.y} dy="0.32em">{l.label}</text>
            ))}
            {/* 마우스 감지 영역: 점보다 넓게 시즌 단위 세로 띠 */}
            {data.map((_, i) => (
              <rect
                key={i}
                className="hit"
                x={x(i) - (W - PAD.left - PAD.right) / (data.length - 1) / 2}
                y={PAD.top}
                width={(W - PAD.left - PAD.right) / (data.length - 1)}
                height={H - PAD.top - PAD.bottom}
                onMouseEnter={() => setHover(i)}
              />
            ))}
          </svg>
          {hover != null && (
            <div className="tooltip" style={{ left: `${(x(hover) / W) * 100}%` }}>
              <strong>시즌 {data[hover].seasonNumber}</strong>
              {data[hover].airDate && <span className="muted"> · {data[hover].airDate!.slice(0, 7)}</span>}
              {data[hover].imdbScore != null && (
                <div>IMDb {data[hover].imdbScore!.toFixed(2)} <span className="muted">({data[hover].imdbRatedEpisodes}회 평균 · {data[hover].imdbVotes?.toLocaleString()}표)</span></div>
              )}
              {data[hover].tmdbScore != null && <div>TMDB {data[hover].tmdbScore!.toFixed(1)}</div>}
            </div>
          )}
        </div>
      )}
      <p className="muted small">IMDb와 TMDB는 시즌을 나누는 방식이 다를 수 있어요 (예: 한 시즌을 두 파트로 나눔).</p>
    </figure>
  )
}
