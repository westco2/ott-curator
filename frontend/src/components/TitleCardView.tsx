import { Link } from 'react-router'
import { CardMarks } from './ReactionButtons'
import { MarkBadges } from './MarkSheet'
import { openMarkSheet } from './sheetStore'
import { longPress } from './longPress'
import { useCanHover } from './useCanHover'
import { useMarks } from './useMarks'
import { TMDB_IMAGE, type Provider, type TitleCard } from '../api/client'
import { ProviderLogo } from './ProviderLogo'
import { topPercent, trustedScore } from './scores'

const MAX_LOGOS = 3


/**
 * 카드의 순위 칸: 모든 카드에 같은 자리에 나온다.
 * 상위 50% 안은 색으로 강조, 그 밖은 회색 "상위 N%", 평가가 적어 순위를 못 매긴 작품은 "평가 적음".
 */
function CardRank({ pct, type }: { pct: number | null | undefined; type: TitleCard['type'] }) {
  const what = type === 'MOVIE' ? '영화' : '드라마'
  if (pct == null) return <span className="rank-pill none" title="투표가 적어 순위를 매기지 않았어요">평가 적음</span>
  const top = topPercent(pct)
  const tier = top <= 5 ? 'q-top' : top <= 15 ? 'q-high' : top <= 50 ? 'q-mid' : 'q-low'
  return (
    <span className={`rank-pill ${tier}`} title={`TMDB·IMDb 평점을 투표 수로 보정해 ${what} 안에서 매긴 순위`}>
      상위 {top}%
    </span>
  )
}

/** 격자 · 검색 결과 · 내 목록 카드 */
export function TitleCardView({ title, providerById, showType = true, note, dimDisliked = true }: {
  title: TitleCard
  providerById: Map<number, Provider>
  showType?: boolean
  /** 포스터 왼쪽 위 작은 표시 (예: "봤어요", "2026-12-03 봄") */
  note?: string
  /** 관심 없음 표시한 작품을 흐리게 (관심 없음 목록 자체에서는 끈다) */
  dimDisliked?: boolean
}) {
  const marks = useMarks()
  const canHover = useCanHover()
  const year = title.releaseDate?.slice(0, 4)
  const imdb = trustedScore(title.imdbScore, title.imdbVotes)
  const tmdb = trustedScore(title.tmdbScore, title.tmdbVotes)
  return (
    <li className={`card${dimDisliked && marks.disliked.has(title.id) ? ' is-disliked' : ''}`}>
      <Link to={`/title/${title.id}`} className="card-link" {...(canHover ? {} : longPress(() => openMarkSheet(title)))}>
        <div className="poster">
          {title.posterPath ? (
            <img src={`${TMDB_IMAGE}/w342${title.posterPath}`} alt="" loading="lazy" />
          ) : (
            <span className="muted">포스터 없음</span>
          )}
          {showType && <span className="badge">{title.type === 'MOVIE' ? '영화' : '드라마'}</span>}
          {note && <span className="badge note">{note}</span>}
          {!canHover && <MarkBadges liked={marks.liked.has(title.id)} watched={marks.watched.has(title.id)} />}
        </div>
        <div className="body">
          <h2 title={title.originalTitle ?? undefined}>{title.titleKo ?? title.originalTitle}</h2>
          <p className="meta">{[year, ...title.genres.slice(0, 2)].filter(Boolean).join(' · ')}</p>
          <p className="card-scores">
            {imdb != null && <span>IMDb <b>{imdb.toFixed(1)}</b></span>}
            {tmdb != null && <span>TMDB <b>{tmdb.toFixed(1)}</b></span>}
            {imdb == null && tmdb == null && <span>{title.tmdbVotes || title.imdbVotes ? '평가가 아직 적어요' : '아직 평점 없음'}</span>}
          </p>
          <div className="card-foot">
            <CardRank pct={title.qualityPct} type={title.type} />
            <span className="providers">
              {title.providerIds.slice(0, MAX_LOGOS).map((id) => {
                const p = providerById.get(id)
                return p ? <ProviderLogo key={id} id={id} name={p.name} logoPath={p.logoPath} /> : null
              })}
              {title.providerIds.length > MAX_LOGOS && <span className="more-logos">+{title.providerIds.length - MAX_LOGOS}</span>}
            </span>
          </div>
        </div>
      </Link>
      {canHover && <CardMarks id={title.id} name={title.titleKo ?? title.originalTitle ?? ''} />}
    </li>
  )
}


/**
 * 같은 종류(영화/드라마) 안의 품질 순위. 상위 5% 이내는 금색, 15% 이내는 밝게, 50% 이내는 흐리게,
 * 그보다 아래는 표시하지 않는다 (경고처럼 보이는 "상위 88%"를 없앤다).
 */
export function QualityBadge({ pct, prefix }: { pct: number | null | undefined; prefix?: string }) {
  if (pct == null) return null
  const top = topPercent(pct)
  if (top > 50) return null
  const tier = top <= 5 ? 'q-top' : top <= 15 ? 'q-high' : 'q-mid'
  return (
    <>
      {prefix}
      <span className={`quality ${tier}`} title="TMDB·IMDb 평점을 투표 수로 보정해 같은 영화/드라마 안에서 매긴 순위">
        상위 {top}%
      </span>
    </>
  )
}
