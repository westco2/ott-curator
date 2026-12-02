import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router'
import { api, TMDB_IMAGE, type Sort, type TitleType } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'

/** 둘러보기: 영화/드라마 · OTT · 장르 · 정렬 필터. 필터는 주소(?type=&provider=…)에 남겨 공유 · 뒤로가기가 된다. */
export function BrowsePage() {
  const [params, setParams] = useSearchParams()
  const type = (params.get('type') as TitleType | null) ?? undefined
  const provider = params.get('provider') ? Number(params.get('provider')) : undefined
  const genre = params.get('genre') ?? undefined
  const sort = (params.get('sort') as Sort | null) ?? 'POPULAR'
  const set = (key: string, value: string | undefined) =>
    setParams((p) => {
      if (value == null) p.delete(key)
      else p.set(key, value)
      return p
    }, { replace: true })

  const { providers, byId } = useProviders()
  const genres = useQuery({ queryKey: ['genres'], queryFn: api.genres, staleTime: 10 * 60_000 })
  const titles = useInfiniteQuery({
    queryKey: ['titles', type, provider, genre, sort],
    queryFn: ({ pageParam }) => api.titles({ type, provider, genre, sort, page: pageParam }),
    initialPageParam: 0,
    getNextPageParam: (last) => ((last.page + 1) * last.size < last.total ? last.page + 1 : undefined),
  })
  const items = titles.data?.pages.flatMap((p) => p.items) ?? []
  const total = titles.data?.pages[0]?.total ?? 0

  return (
    <>
      <div className="page-head">
        <h1>둘러보기</h1>
        <p className="muted">{titles.isSuccess ? `${total.toLocaleString()}편` : ''}</p>
      </div>
      <nav className="filters" aria-label="필터">
        <div className="chips">
          <Chip active={!type} onClick={() => set('type', undefined)}>전체</Chip>
          <Chip active={type === 'MOVIE'} onClick={() => set('type', 'MOVIE')}>영화</Chip>
          <Chip active={type === 'TV'} onClick={() => set('type', 'TV')}>드라마</Chip>
          <span className="divider" aria-hidden />
          <Chip active={sort === 'POPULAR'} onClick={() => set('sort', undefined)}>인기순</Chip>
          <Chip active={sort === 'QUALITY'} onClick={() => set('sort', 'QUALITY')}>평점순</Chip>
          <Chip active={sort === 'LATEST'} onClick={() => set('sort', 'LATEST')}>최신순</Chip>
        </div>
        <div className="chips">
          <Chip active={!provider} onClick={() => set('provider', undefined)}>모든 OTT</Chip>
          {providers.map((p) => (
            <Chip key={p.id} active={provider === p.id} onClick={() => set('provider', String(p.id))}>
              {p.logoPath && <img src={`${TMDB_IMAGE}/w45${p.logoPath}`} alt="" />}
              {p.name}
            </Chip>
          ))}
        </div>
        <div className="chips">
          <Chip active={!genre} onClick={() => set('genre', undefined)}>모든 장르</Chip>
          {genres.data
            ?.filter((g) => g.count > 0)
            .map((g) => (
              <Chip key={g.code} active={genre === g.code} onClick={() => set('genre', g.code)}>
                {g.nameKo}
              </Chip>
            ))}
        </div>
      </nav>

      {titles.isError && <p className="notice">목록을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>}
      <ul className="grid">
        {items.map((t) => (
          <TitleCardView key={t.id} title={t} providerById={byId} />
        ))}
      </ul>
      {titles.hasNextPage && (
        <button className="more" onClick={() => titles.fetchNextPage()} disabled={titles.isFetchingNextPage}>
          {titles.isFetchingNextPage ? '불러오는 중…' : '더 보기'}
        </button>
      )}
    </>
  )
}

function Chip({ active, onClick, children }: { active: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button className={`chip${active ? ' active' : ''}`} aria-pressed={active} onClick={onClick}>
      {children}
    </button>
  )
}
