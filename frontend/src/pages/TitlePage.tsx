import { useQuery } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { api, TMDB_IMAGE, type Award, type ReviewSummary } from '../api/client'
import { QualityBadge } from '../components/TitleCardView'
import { SeasonChart } from '../components/SeasonChart'
import { ReactionButtons } from '../components/ReactionButtons'

const ASPECT_KO: Record<string, string> = {
  ACTING: '연기', STORY: '이야기', DIRECTION: '연출', VISUALS: '영상미', MUSIC: '음악', ENDING: '결말',
}
const MONETIZATION_KO: Record<string, string> = { FLATRATE: '구독', FREE: '무료', ADS: '광고형', RENT: '대여', BUY: '구매' }

export function TitlePage() {
  const id = Number(useParams().id)
  const title = useQuery({ queryKey: ['title', id], queryFn: () => api.title(id), enabled: Number.isFinite(id) })
  const seasons = useQuery({
    queryKey: ['seasons', id],
    queryFn: () => api.seasons(id),
    enabled: title.data?.type === 'TV',
  })

  if (title.isPending) return <p className="muted">불러오는 중…</p>
  if (title.isError) return <p className="notice">작품을 찾을 수 없습니다.</p>
  const t = title.data
  const directors = t.credits.filter((c) => c.role !== 'CAST')
  const cast = t.credits.filter((c) => c.role === 'CAST')
  const meta = [
    t.type === 'MOVIE' ? '영화' : '드라마',
    t.releaseDate?.slice(0, 4),
    t.runtimeMinutes ? `${t.runtimeMinutes}분` : null,
    t.seasonCount ? `시즌 ${t.seasonCount}개` : null,
    t.episodeCount ? `${t.episodeCount}화` : null,
    t.originCountries.join(', ') || null,
  ].filter(Boolean)

  return (
    <article className="title-page">
      <header className="title-hero" style={t.backdropPath ? { backgroundImage: `url(${TMDB_IMAGE}/w1280${t.backdropPath})` } : undefined}>
        <div className="title-hero-inner">
          {t.posterPath && <img className="title-poster" src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" />}
          <div>
            <h1>{t.titleKo ?? t.originalTitle}</h1>
            {t.originalTitle && t.originalTitle !== t.titleKo && <p className="muted">{t.originalTitle}</p>}
            <p className="muted">{meta.join(' · ')}</p>
            <p className="genres">{t.genres.map((g) => <span key={g} className="pill">{g}</span>)}</p>
            <p className="scores big">
              {t.tmdb && <span>TMDB {t.tmdb.score.toFixed(1)} <small className="muted">({t.tmdb.votes.toLocaleString()}표)</small></span>}
              {t.imdb && <span>IMDb {t.imdb.score.toFixed(1)} <small className="muted">({t.imdb.votes.toLocaleString()}표)</small></span>}
              {t.quality.combinedPct != null && <QualityBadge pct={t.quality.combinedPct} />}
            </p>
            {t.reviews?.oneLiner && <p className="one-liner">“{t.reviews.oneLiner}”</p>}
            <ReactionButtons id={t.id} reaction={t.reaction} />
          </div>
        </div>
      </header>

      <div className="title-body">
        <section>
          <h2>볼 수 있는 곳</h2>
          {t.providers.length === 0 ? (
            <p className="muted">지금은 구독형 OTT에 없습니다.</p>
          ) : (
            <ul className="offers">
              {t.providers.map((p) => (
                <li key={`${p.providerId}-${p.monetization}`}>
                  {p.logoPath && <img src={`${TMDB_IMAGE}/w92${p.logoPath}`} alt="" />}
                  <span>{p.name}</span>
                  <span className="muted">{MONETIZATION_KO[p.monetization] ?? p.monetization}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        {t.overview && (
          <section>
            <h2>줄거리</h2>
            <p className="overview">{t.overview}</p>
          </section>
        )}

        {t.type === 'TV' && seasons.data && seasons.data.filter((s) => s.seasonNumber > 0).length >= 2 && (
          <section>
            <h2>시즌별 평점</h2>
            <SeasonChart seasons={seasons.data} />
          </section>
        )}

        {t.awards.length > 0 && <AwardSection awards={t.awards} />}

        {t.reviews && <ReviewSection r={t.reviews} />}

        {(directors.length > 0 || cast.length > 0) && (
          <section>
            <h2>제작 · 출연</h2>
            <ul className="people">
              {[...directors, ...cast].map((c, i) => (
                <li key={`${c.name}-${i}`}>
                  {c.profilePath ? (
                    <img className="face" src={`${TMDB_IMAGE}/w185${c.profilePath}`} alt="" loading="lazy" />
                  ) : (
                    <span className="face" aria-hidden />
                  )}
                  <strong>{c.name}</strong>
                  <span className="muted">{c.role === 'CAST' ? (c.character ?? '출연') : c.role === 'DIRECTOR' ? '감독' : '제작'}</span>
                </li>
              ))}
            </ul>
          </section>
        )}

        {t.tags.length > 0 && (
          <section>
            <h2>태그</h2>
            <p className="genres">{t.tags.map((tag) => <span key={tag.code} className="pill">#{tag.nameKo}</span>)}</p>
          </section>
        )}
      </div>
    </article>
  )
}

function ReviewSection({ r }: { r: ReviewSummary }) {
  const aspects = Object.entries(r.aspects)
    .map(([k, v]) => ({ name: ASPECT_KO[k] ?? k, ...v, total: v.pos + v.neg + v.neu }))
    .filter((a) => a.total > 0)
    .sort((a, b) => b.total - a.total)
  const hasSummary = r.oneLiner != null
  if (r.reviewCount === 0 && !hasSummary) return null
  return (
    <section>
      <h2>리뷰 여론</h2>
      {r.reviewCount > 0 && (
        <>
          <p>
            리뷰 {r.reviewCount}개 · 긍정 {r.positiveCount} · 부정 {r.negativeCount} · 혼합 {r.mixedCount}
            {r.positiveRatio != null && <> · 호평 {Math.round(r.positiveRatio * 100)}%</>}
          </p>
          {aspects.length > 0 && (
            <ul className="aspects">
              {aspects.map((a) => (
                <li key={a.name}>
                  <span>{a.name}</span>
                  <span className="muted">호평 {a.pos} · 혹평 {a.neg}{a.neu ? ` · 중립 ${a.neu}` : ''}</span>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
      {hasSummary && (
        <div className="ai-summary">
          {r.consensus && <p>{r.consensus}</p>}
          <div className="pros-cons">
            <div><h3>장점</h3><ul>{r.pros.map((p) => <li key={p}>{p}</li>)}</ul></div>
            <div><h3>아쉬운 점</h3><ul>{r.cons.map((c) => <li key={c}>{c}</li>)}</ul></div>
          </div>
          {r.recommendFor && <p><strong>추천</strong> {r.recommendFor}</p>}
          {r.notFor && <p><strong>비추천</strong> {r.notFor}</p>}
          <p className="muted small">
            AI가 리뷰 분석 결과를 바탕으로 쓴 요약입니다 ({r.summaryModel}){r.insufficientReviews ? ' · 리뷰가 적어 줄거리 위주로 작성' : ''}.
          </p>
        </div>
      )}
    </section>
  )
}

function AwardSection({ awards }: { awards: Award[] }) {
  const major = awards.filter((a) => a.ceremony)
  const others = awards.filter((a) => !a.ceremony)
  const byCeremony = new Map<string, Award[]>()
  major.forEach((a) => byCeremony.set(a.ceremony!, [...(byCeremony.get(a.ceremony!) ?? []), a]))
  const wins = awards.filter((a) => a.result === 'WON').length
  return (
    <section>
      <h2>수상 · 후보</h2>
      <p className="muted small">수상 {wins}건 · 후보 {awards.length - wins}건 (위키데이터 기준)</p>
      {byCeremony.size > 0 && (
        <ul className="awards">
          {[...byCeremony].map(([ceremony, list]) => (
            <li key={ceremony}>
              <span className="ceremony">{ceremony}</span>
              <ul>{list.map((a, i) => <AwardLine key={i} a={a} />)}</ul>
            </li>
          ))}
        </ul>
      )}
      {others.length > 0 && (
        <details className="more-awards" open={byCeremony.size === 0}>
          <summary>그 밖의 시상식 {others.length}건</summary>
          <ul className="awards"><li><span /><ul>{others.map((a, i) => <AwardLine key={i} a={a} />)}</ul></li></ul>
        </details>
      )}
    </section>
  )
}

function AwardLine({ a }: { a: Award }) {
  const won = a.result === 'WON'
  return (
    <li className={won ? 'award-won' : undefined}>
      <span className={`award-tag${won ? ' won' : ''}`}>{won ? '수상' : '후보'}</span>
      {a.nameKo ?? a.nameEn}
      {a.year ? <span className="muted"> · {a.year}</span> : null}
    </li>
  )
}
