import { useLayoutEffect, useRef, useState } from 'react'
import type { Season } from '../api/client'

/**
 * 시즌별 평점 추이 (꺾은선 + 점). 시즌은 시간 순서라 선으로 잇고, 평점 차이가 작아(7.3 vs 8.2)
 * 막대 대신 축을 좁힌 선 차트로 그린다. 계열 2개: IMDb(에피소드 평균), TMDB(시즌 점수, 없을 수 있음).
 * 색만으로 구분하지 않도록 범례 + 선 끝 이름 + 점 모양(원/사각)을 함께 쓰고, 표 보기를 둔다.
 *
 * 시즌이 많으면(심슨 가족 30+ 시즌) x축 이름을 1 · 2 · 5 · 10 간격으로 솎아 겹치지 않게 하고, 정확한 시즌은
 * 마우스를 올리면 나오는 설명과 표 보기로 확인한다. 차트는 실제 화면 폭으로 그려 휴대폰에서도 글자가 작아지지 않는다.
 */
const H = 220
/** x축 이름 하나에 필요한 최소 간격(px) */
const LABEL_GAP = 36
const STEPS = [1, 2, 5, 10, 20]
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
  const wrap = useRef<HTMLDivElement>(null)
  const [W, setW] = useState(640)
  useLayoutEffect(() => {
    const el = wrap.current
    if (!el) return
    const observer = new ResizeObserver(([e]) => setW(Math.max(280, Math.round(e.contentRect.width))))
    observer.observe(el)
    return () => observer.disconnect()
  }, [showTable])
  if (data.length < 2) return null

  const values = data.flatMap((s) => [s.imdbScore, s.tmdbScore]).filter((v): v is number => v != null)
  const lo = Math.max(0, Math.floor(Math.min(...values) - 0.5))
  const hi = Math.min(10, Math.ceil(Math.max(...values) + 0.3))
  const x = (i: number) => PAD.left + (data.length === 1 ? 0 : (i * (W - PAD.left - PAD.right)) / (data.length - 1))
  const y = (v: number) => PAD.top + ((hi - v) * (H - PAD.top - PAD.bottom)) / (hi - lo)
  const ticks = Array.from({ length: hi - lo + 1 }, (_, i) => lo + i)
  const present = SERIES.filter((s) => data.some((d) => d[s.key] != null))
  const band = (W - PAD.left - PAD.right) / (data.length - 1)
  // 이름 간격이 LABEL_GAP 이상이 되는 가장 작은 간격 (1, 2, 5, 10, 20 시즌마다)
  const step = STEPS.find((n) => band * n >= LABEL_GAP) ?? STEPS[STEPS.length - 1]
  const showLabel = (i: number) => {
    const n = data[i].seasonNumber
    if (i === 0) return true
    if (i === data.length - 1) return band * (data.length - 1 - lastLabeled(data.length - 1)) >= LABEL_GAP * 0.8
    return n % step === 0 && band * i >= LABEL_GAP * 0.8   // 첫 시즌 이름과 너무 붙으면 생략
  }
  /** i보다 앞에서 이름이 붙는 마지막 시즌 위치 (마지막 시즌 이름이 바로 앞 이름과 겹치지 않게) */
  function lastLabeled(i: number) {
    for (let k = i - 1; k > 0; k--) if (data[k].seasonNumber % step === 0) return k
    return 0
  }
  const dotR = band < 14 ? 3 : 4.5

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
        <div className="chart-wrap" ref={wrap}>
          <svg viewBox={`0 0 ${W} ${H}`} width={W} height={H} role="img" aria-label="시즌별 평점 추이" onMouseLeave={() => setHover(null)}>
            {ticks.map((t) => (
              <g key={t}>
                <line className="gridline" x1={PAD.left} x2={W - PAD.right} y1={y(t)} y2={y(t)} />
                <text className="axis" x={PAD.left - 8} y={y(t)} dy="0.32em" textAnchor="end">{t}</text>
              </g>
            ))}
            {data.map((d, i) =>
              showLabel(i) ? (
                <g key={d.seasonNumber}>
                  {step > 1 && <line className="tick" x1={x(i)} x2={x(i)} y1={H - PAD.bottom} y2={H - PAD.bottom + 4} />}
                  <text className="axis" x={x(i)} y={H - PAD.bottom + 18} textAnchor="middle">
                    {step > 1 ? d.seasonNumber : `S${d.seasonNumber}`}
                  </text>
                </g>
              ) : null,
            )}
            {step > 1 && (
              <text className="axis" x={W - PAD.right + 10} y={H - PAD.bottom + 18}>시즌</text>
            )}
            {hover != null && <line className="crosshair" x1={x(hover)} x2={x(hover)} y1={PAD.top} y2={H - PAD.bottom} />}
            {present.map((s) => (
              <g key={s.key} className={s.className}>
                <path className="line" d={path(s.key)} />
                {data.map((d, i) =>
                  d[s.key] == null ? null : s.shape === 'circle' ? (
                    <circle key={i} className="dot" cx={x(i)} cy={y(d[s.key]!)} r={hover === i ? dotR + 1.5 : dotR} />
                  ) : (
                    <rect key={i} className="dot" x={x(i) - dotR} y={y(d[s.key]!) - dotR} width={dotR * 2} height={dotR * 2} rx={dotR > 3 ? 2 : 1} />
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
                x={x(i) - band / 2}
                y={PAD.top}
                width={band}
                height={H - PAD.top - PAD.bottom}
                onMouseEnter={() => setHover(i)}
              />
            ))}
          </svg>
          {hover != null && (
            <div className="tooltip" style={{ left: `${Math.min(Math.max(x(hover), 110), W - 110)}px` }}>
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
