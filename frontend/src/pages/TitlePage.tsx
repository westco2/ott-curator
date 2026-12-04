import { X } from 'lucide-react'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { api, TMDB_IMAGE, type Award, type ReviewSummary, type TitleView } from '../api/client'
import { QualityBadge } from '../components/TitleCardView'
import { SeasonChart } from '../components/SeasonChart'
import { MarkButtons } from '../components/ReactionButtons'
import { Row } from '../components/Row'
import { ProviderLogo } from '../components/ProviderLogo'

/** 넓은 화면만 원본 크기 배경 (w1280은 1600px로 늘리면 흐릿하다), 나머지는 가벼운 w1280 */
const BACKDROP_SIZE = window.innerWidth * window.devicePixelRatio > 1400 ? 'original' : 'w1280'

const ASPECT_KO: Record<string, string> = {
  ACTING: '연기', STORY: '이야기', DIRECTION: '연출', VISUALS: '영상미', MUSIC: '음악', ENDING: '결말',
}
const MONETIZATION_KO: Record<string, string> = { FLATRATE: '구독', FREE: '무료', ADS: '광고형', RENT: '대여', BUY: '구매' }

/** 작품 상세: 위는 배경 이미지와 기본 정보, 아래는 본문(왼쪽) + 볼 수 있는 곳 · 평점(오른쪽), 맨 아래 비슷한 작품 */
export function TitlePage() {
  const id = Number(useParams().id)
  const title = useQuery({ queryKey: ['title', id], queryFn: () => api.title(id), enabled: Number.isFinite(id) })
  const seasons = useQuery({
    queryKey: ['seasons', id],
    queryFn: () => api.seasons(id),
    enabled: title.data?.type === 'TV',
  })
  const similar = useQuery({ queryKey: ['similar', id], queryFn: () => api.similar(id), enabled: title.isSuccess })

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
      <header className="title-hero">
        {t.backdropPath && (
          <div className="title-backdrop" aria-hidden style={{ backgroundImage: `url(${TMDB_IMAGE}/${BACKDROP_SIZE}${t.backdropPath})` }} />
        )}
        <div className="title-hero-inner">
          {t.posterPath && <img className="title-poster" src={`${TMDB_IMAGE}/w342${t.posterPath}`} alt="" />}
          <div className="title-head">
            <h1>{t.titleKo ?? t.originalTitle}</h1>
            {t.originalTitle && t.originalTitle !== t.titleKo && <p className="muted">{t.originalTitle}</p>}
            <p className="muted">{meta.join(' · ')}</p>
            <p className="genres">{t.genres.map((g) => <span key={g} className="pill">{g}</span>)}</p>
            {t.reviews?.oneLiner && <p className="one-liner">“{t.reviews.oneLiner}”</p>}
            <div className="title-actions">
              <MarkButtons id={t.id} watchedAt={t.watchedAt} />
            </div>
          </div>
        </div>
      </header>

      <div className="title-layout">
        <aside className="title-side">
          <RatingCard t={t} />
          <section className="side-card">
            <h2>볼 수 있는 곳</h2>
            {t.providers.length === 0 ? (
              <p className="muted small">지금은 OTT에 없습니다.</p>
            ) : (
              <ul className="offers">
                {t.providers.map((p) => (
                  <li key={`${p.providerId}-${p.monetization}`}>
                    <ProviderLogo id={p.providerId} name={p.name} logoPath={p.logoPath} size="w92" decorative />
                    <span>{p.name}</span>
                    <span className={`offer-kind ${p.monetization.toLowerCase()}`}>{MONETIZATION_KO[p.monetization] ?? p.monetization}</span>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </aside>

        <div className="title-body">
          {t.overview && (
            <section>
              <h2>줄거리</h2>
              <p className="overview">{t.overview}</p>
            </section>
          )}

          {t.reviews && <ReviewSection r={t.reviews} />}

          {t.type === 'TV' && seasons.data && seasons.data.filter((s) => s.seasonNumber > 0).length >= 2 && (
            <section>
              <h2>시즌별 평점</h2>
              <SeasonChart seasons={seasons.data} />
            </section>
          )}

          {t.awards.length > 0 && <AwardSection awards={t.awards} />}

          {(directors.length > 0 || cast.length > 0) && <People titleId={t.id} people={[...directors, ...cast]} />}

          {t.tags.length > 0 && (
            <section>
              <h2>태그</h2>
              <p className="genres">{t.tags.map((tag) => <span key={tag.code} className="pill">#{tag.nameKo}</span>)}</p>
            </section>
          )}
        </div>
      </div>

      {similar.data && similar.data.length >= 4 && (
        <div className="similar">
          <Row row={{ key: `similar-${t.id}`, title: '비슷한 작품', subtitle: '감독 · 소재 · 분위기가 겹치는 작품', kind: 'ROW', items: similar.data, ranks: null }} />
        </div>
      )}
    </article>
  )
}

/** TMDB · IMDb 평점과 품질 순위 */
function RatingCard({ t }: { t: TitleView }) {
  if (!t.tmdb && !t.imdb) return null
  return (
    <section className="side-card rating-card">
      <h2>평점</h2>
      <dl className="ratings">
        {t.tmdb && (
          <div>
            <dt>TMDB</dt>
            <dd><b>{t.tmdb.score.toFixed(1)}</b><span className="muted">{t.tmdb.votes.toLocaleString()}표</span></dd>
          </div>
        )}
        {t.imdb && (
          <div>
            <dt>IMDb</dt>
            <dd><b>{t.imdb.score.toFixed(1)}</b><span className="muted">{t.imdb.votes.toLocaleString()}표</span></dd>
          </div>
        )}
      </dl>
      {t.quality.combinedPct != null && (
        <p className="small muted rating-rank">
          <QualityBadge pct={t.quality.combinedPct} /> {t.type === 'MOVIE' ? '영화' : '드라마'} 중 순위 (투표 수 보정)
        </p>
      )}
    </section>
  )
}

/**
 * 리뷰 여론: 긍정 · 혼합 · 부정 비율 막대, 측면별 호평/혹평 막대(가운데 기준 좌우), AI 요약.
 * 색은 긍정 = 파랑, 부정 = 주황, 혼합 = 회색 (색맹에도 구분되는 조합). 숫자 라벨을 함께 써서 색만으로 읽지 않게 한다.
 */
function ReviewSection({ r }: { r: ReviewSummary }) {
  const aspects = Object.entries(r.aspects)
    .map(([k, v]) => ({ name: ASPECT_KO[k] ?? k, ...v, total: v.pos + v.neg + v.neu }))
    .filter((a) => a.pos + a.neg > 0)
    .sort((a, b) => b.total - a.total)
  const maxSide = Math.max(1, ...aspects.map((a) => Math.max(a.pos, a.neg)))
  const hasSummary = r.oneLiner != null
  if (r.reviewCount === 0 && !hasSummary) return null
  const pct = (n: number) => (r.reviewCount ? Math.round((n / r.reviewCount) * 100) : 0)
  return (
    <section className="reviews">
      <h2>리뷰 여론 <span className="muted small">TMDB 사용자 리뷰 {r.reviewCount}개 분석</span></h2>
      <p className="review-source muted small">
        해외 영화 · 드라마 사이트 TMDB에 올라온 사용자 리뷰(대부분 영어)를 AI가 읽고 정리했어요. 국내 시청자 반응과는 다를 수 있어요.
      </p>
      {r.reviewCount > 0 && (
        <div className="review-card">
          {r.positiveRatio != null && (
            <p className="review-score">
              <b>{Math.round(r.positiveRatio * 100)}%</b> 호평
              <span className="muted small"> (혼합 리뷰는 절반으로 계산)</span>
              {r.reviewCount < 5 && <span className="muted small"> · 리뷰가 적어 참고용</span>}
            </p>
          )}
          <div className="sentiment-bar" role="img" aria-label={`긍정 ${r.positiveCount}개, 혼합 ${r.mixedCount}개, 부정 ${r.negativeCount}개`}>
            {r.positiveCount > 0 && <span className="pos" style={{ flexGrow: r.positiveCount }} />}
            {r.mixedCount > 0 && <span className="mix" style={{ flexGrow: r.mixedCount }} />}
            {r.negativeCount > 0 && <span className="neg" style={{ flexGrow: r.negativeCount }} />}
          </div>
          <ul className="sentiment-legend">
            <li><i className="pos" />긍정 {r.positiveCount}<span className="muted"> ({pct(r.positiveCount)}%)</span></li>
            <li><i className="mix" />혼합 {r.mixedCount}<span className="muted"> ({pct(r.mixedCount)}%)</span></li>
            <li><i className="neg" />부정 {r.negativeCount}<span className="muted"> ({pct(r.negativeCount)}%)</span></li>
          </ul>

          {aspects.length > 0 && (
            <div className="aspect-chart">
              <p className="aspect-head muted small"><span>혹평</span><span /><span>호평</span></p>
              <ul>
                {aspects.map((a) => (
                  <li key={a.name} aria-label={`${a.name}: 호평 ${a.pos}, 혹평 ${a.neg}`}>
                    <span className="aspect-neg">
                      <span className="num">{a.neg || ''}</span>
                      <span className="bar neg" style={{ width: `${(a.neg / maxSide) * 100}%` }} />
                    </span>
                    <span className="aspect-name">{a.name}</span>
                    <span className="aspect-pos">
                      <span className="bar pos" style={{ width: `${(a.pos / maxSide) * 100}%` }} />
                      <span className="num">{a.pos || ''}</span>
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}
      {hasSummary && (
        <div className="ai-summary">
          {r.consensus && <p className="consensus">{r.consensus}</p>}
          <div className="pros-cons">
            {r.pros.length > 0 && <div className="pros"><h3>좋았던 점</h3><ul>{r.pros.map((p) => <li key={p}>{p}</li>)}</ul></div>}
            {r.cons.length > 0 && <div className="cons"><h3>아쉬운 점</h3><ul>{r.cons.map((c) => <li key={c}>{c}</li>)}</ul></div>}
          </div>
          {(r.recommendFor || r.notFor) && (
            <dl className="fit">
              {r.recommendFor && <><dt>이런 분께</dt><dd>{r.recommendFor}</dd></>}
              {r.notFor && <><dt>이런 분은 글쎄</dt><dd>{r.notFor}</dd></>}
            </dl>
          )}
          <p className="muted small">
            AI가 TMDB 사용자 리뷰 분석 결과를 바탕으로 쓴 요약입니다{r.insufficientReviews ? ' · 리뷰가 적어 줄거리 위주로 작성' : ''}.
          </p>
        </div>
      )}
    </section>
  )
}

const AWARD_PREVIEW = 6

function AwardSection({ awards }: { awards: Award[] }) {
  const [all, setAll] = useState(false)
  const major = awards.filter((a) => a.ceremony)
  const others = awards.filter((a) => !a.ceremony)
  const wins = awards.filter((a) => a.result === 'WON').length
  // 접힌 상태에서는 주요 시상식의 앞쪽 몇 줄만 (수상이 먼저 정렬돼 있다)
  const shown = all ? major : major.slice(0, AWARD_PREVIEW)
  const byCeremony = new Map<string, Award[]>()
  shown.forEach((a) => byCeremony.set(a.ceremony!, [...(byCeremony.get(a.ceremony!) ?? []), a]))
  const showOthers = all || major.length === 0
  const hidden = major.length - shown.length + (showOthers ? 0 : others.length)
  return (
    <section>
      <h2>수상 · 후보 <span className="muted small">수상 {wins} · 후보 {awards.length - wins} (위키데이터)</span></h2>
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
      {showOthers && others.length > 0 && (
        <ul className="awards"><li><span className="ceremony">그 밖의 시상식</span><ul>{others.map((a, i) => <AwardLine key={i} a={a} />)}</ul></li></ul>
      )}
      {(hidden > 0 || all) && (
        <button className="link-button" onClick={() => setAll((v) => !v)}>
          {all ? '접기' : `${hidden}건 더 보기`}
        </button>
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

/** 모바일에서 처음에 보여 줄 사람 수 (PC는 저장된 사람 모두) */
const PEOPLE_PREVIEW = 5

/**
 * 제작 · 출연. 수집 때 저장한 사람(감독 · 제작 + 출연 10명)을 먼저 보여 주고, 모바일은 그중 PEOPLE_PREVIEW명만.
 * "전체 보기"는 TMDB에서 전체 출연 · 제작진을 받아 모달로. 사람을 누르면 그 사람의 작품 화면으로.
 */
function People({ titleId, people }: { titleId: number; people: TitleView['credits'] }) {
  const [open, setOpen] = useState(false)
  return (
    <section>
      <div className="section-head">
        <h2>제작 · 출연</h2>
        {/* 휴대폰에서 사람이 많아 아래 "전체 출연 · 제작진 보기" 버튼이 나오면 이 링크는 숨긴다 (같은 버튼이 두 곳에 있지 않게) */}
        <button className={`link-button people-all${people.length > PEOPLE_PREVIEW ? ' has-more' : ''}`} onClick={() => setOpen(true)}
          aria-haspopup="dialog">전체 보기</button>
      </div>
      <ul className="people preview">
        {people.map((c, i) => (
          <PersonItem key={`${c.personId}-${c.role}-${i}`} id={c.personId} name={c.name} profilePath={c.profilePath}
            role={c.role === 'CAST' ? (c.character ?? '출연') : c.role === 'DIRECTOR' ? '감독' : '크리에이터'} />
        ))}
      </ul>
      {people.length > PEOPLE_PREVIEW && (
        <button className="secondary-button people-more" onClick={() => setOpen(true)}>전체 출연 · 제작진 보기</button>
      )}
      {open && <CreditsDialog titleId={titleId} fallback={people} onClose={() => setOpen(false)} />}
    </section>
  )
}

function PersonItem({ id, name, profilePath, role }: { id: number; name: string; profilePath: string | null; role: string | null }) {
  return (
    <li>
      <Link to={`/person/${id}`} className="person-link">
        {profilePath ? (
          <img className="face" src={`${TMDB_IMAGE}/w185${profilePath}`} alt="" loading="lazy" />
        ) : (
          <span className="face" aria-hidden />
        )}
        <strong>{name}</strong>
        <span className="muted">{role ?? '출연'}</span>
      </Link>
    </li>
  )
}

/** 전체 출연 · 제작진 모달. TMDB에서 받지 못하면 저장해 둔 사람만이라도 보여 준다 */
function CreditsDialog({ titleId, fallback, onClose }: { titleId: number; fallback: TitleView['credits']; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null)
  const credits = useQuery({ queryKey: ['credits', titleId], queryFn: () => api.credits(titleId), staleTime: 60 * 60_000 })
  // 정리 함수에서 close()를 부르면 개발 모드(StrictMode)의 두 번 실행 때 close 이벤트 → onClose로 바로 닫혀 버린다.
  // 모달은 화면에서 빠지면 저절로 닫히므로 열기만 한다
  useEffect(() => {
    if (ref.current && !ref.current.open) ref.current.showModal()
  }, [])
  const crew = credits.data?.crew
    ?? fallback.filter((c) => c.role !== 'CAST').map((c) => ({ id: c.personId, name: c.name, profilePath: c.profilePath, role: c.role === 'DIRECTOR' ? '감독' : '크리에이터' }))
  const cast = credits.data?.cast
    ?? fallback.filter((c) => c.role === 'CAST').map((c) => ({ id: c.personId, name: c.name, profilePath: c.profilePath, role: c.character }))
  return (
    <dialog ref={ref} className="credits-dialog" aria-labelledby="credits-title" onClose={onClose}
      onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div className="credits-body">
        <header>
          <h2 id="credits-title">제작 · 출연</h2>
          <button className="icon-button" onClick={onClose} aria-label="닫기"><X size={20} aria-hidden /></button>
        </header>
        {credits.isPending && <p className="muted small" role="status">전체 출연진을 불러오는 중…</p>}
        {credits.isError && <p className="muted small" role="status">전체 목록을 불러오지 못해 일부만 보여요.</p>}
        {crew.length > 0 && (
          <>
            <h3>제작 <span className="muted">{crew.length}</span></h3>
            <ul className="people">{crew.map((p) => <PersonItem key={`c${p.id}`} {...p} />)}</ul>
          </>
        )}
        {cast.length > 0 && (
          <>
            <h3>출연 <span className="muted">{cast.length}</span></h3>
            <ul className="people">{cast.map((p) => <PersonItem key={`a${p.id}`} {...p} />)}</ul>
          </>
        )}
      </div>
    </dialog>
  )
}
