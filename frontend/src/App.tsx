import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, TMDB_IMAGE, type Provider, type Sort, type TitleCard, type TitleType } from './api/client'

export default function App() {
  const [type, setType] = useState<TitleType | undefined>()
  const [provider, setProvider] = useState<number | undefined>()
  const [genre, setGenre] = useState<string | undefined>()
  const [sort, setSort] = useState<Sort>('POPULAR')

  const providers = useQuery({ queryKey: ['providers'], queryFn: api.providers })
  const genres = useQuery({ queryKey: ['genres'], queryFn: api.genres })
  const providerById = new Map((providers.data ?? []).map((p) => [p.id, p]))

  const titles = useInfiniteQuery({
    queryKey: ['titles', type, provider, genre, sort],
    queryFn: ({ pageParam }) => api.titles({ type, provider, genre, sort, page: pageParam }),
    initialPageParam: 0,
    getNextPageParam: (last) => ((last.page + 1) * last.size < last.total ? last.page + 1 : undefined),
  })
  const items = titles.data?.pages.flatMap((p) => p.items) ?? []
  const total = titles.data?.pages[0]?.total ?? 0

  return (
    <div className="app">
      <header className="header">
        <h1>OTT Curator</h1>
        <p className="muted">{titles.isSuccess ? `${total.toLocaleString()}편` : ''}</p>
      </header>

      <nav className="filters" aria-label="필터">
        <div className="chips">
          <Chip active={!type} onClick={() => setType(undefined)}>전체</Chip>
          <Chip active={type === 'MOVIE'} onClick={() => setType('MOVIE')}>영화</Chip>
          <Chip active={type === 'TV'} onClick={() => setType('TV')}>드라마</Chip>
          <span className="divider" aria-hidden />
          <Chip active={sort === 'POPULAR'} onClick={() => setSort('POPULAR')}>인기순</Chip>
          <Chip active={sort === 'QUALITY'} onClick={() => setSort('QUALITY')}>평점순</Chip>
        </div>
        <div className="chips">
          <Chip active={!provider} onClick={() => setProvider(undefined)}>모든 OTT</Chip>
          {providers.data?.map((p) => (
            <Chip key={p.id} active={provider === p.id} onClick={() => setProvider(p.id)}>
              {p.logoPath && <img src={`${TMDB_IMAGE}/w45${p.logoPath}`} alt="" />}
              {p.name}
            </Chip>
          ))}
        </div>
        <div className="chips">
          <Chip active={!genre} onClick={() => setGenre(undefined)}>모든 장르</Chip>
          {genres.data
            ?.filter((g) => g.count > 0)
            .map((g) => (
              <Chip key={g.code} active={genre === g.code} onClick={() => setGenre(g.code)}>
                {g.nameKo}
              </Chip>
            ))}
        </div>
      </nav>

      {titles.isError && <p className="notice">목록을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>}
      {titles.isSuccess && total === 0 && (
        <p className="notice">
          아직 수집된 작품이 없습니다. 관리 API로 <code>tmdbCollectJob</code>을 실행하세요.
        </p>
      )}

      <ul className="grid">
        {items.map((t) => (
          <Card key={t.id} title={t} providerById={providerById} />
        ))}
      </ul>

      {titles.hasNextPage && (
        <button className="more" onClick={() => titles.fetchNextPage()} disabled={titles.isFetchingNextPage}>
          {titles.isFetchingNextPage ? '불러오는 중…' : '더 보기'}
        </button>
      )}

      <footer className="footer muted">
        This product uses the TMDB API but is not endorsed or certified by TMDB. · Watch provider data by JustWatch.
        · Ratings courtesy of IMDb (non-commercial use).
      </footer>
    </div>
  )
}

function Chip({ active, onClick, children }: { active: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button className={`chip${active ? ' active' : ''}`} aria-pressed={active} onClick={onClick}>
      {children}
    </button>
  )
}

function Card({ title, providerById }: { title: TitleCard; providerById: Map<number, Provider> }) {
  const year = title.releaseDate?.slice(0, 4)
  return (
    <li className="card">
      <div className="poster">
        {title.posterPath ? (
          <img src={`${TMDB_IMAGE}/w342${title.posterPath}`} alt="" loading="lazy" />
        ) : (
          <span className="muted">포스터 없음</span>
        )}
        <span className="badge">{title.type === 'MOVIE' ? '영화' : '드라마'}</span>
      </div>
      <div className="body">
        <h2 title={title.originalTitle ?? undefined}>{title.titleKo ?? title.originalTitle}</h2>
        <p className="muted">
          {[year, ...title.genres.slice(0, 2)].filter(Boolean).join(' · ')}
        </p>
        <p className="scores">
          {title.tmdbScore != null && <span>TMDB {title.tmdbScore.toFixed(1)}</span>}
          {title.imdbScore != null && <span>IMDb {title.imdbScore.toFixed(1)}</span>}
          {title.qualityPct != null && (
            <span className="quality" title="TMDB·IMDb 평점을 투표 수로 보정해 같은 영화/드라마 안에서 매긴 순위">
              상위 {Math.max(1, Math.round((1 - title.qualityPct) * 100))}%
            </span>
          )}
        </p>
        <p className="providers">
          {title.providerIds.map((id) => {
            const p = providerById.get(id)
            return p?.logoPath ? <img key={id} src={`${TMDB_IMAGE}/w45${p.logoPath}`} alt={p.name} title={p.name} /> : null
          })}
        </p>
      </div>
    </li>
  )
}
