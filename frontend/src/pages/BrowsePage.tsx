import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router'
import { api, type Sort, type TitleType } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'
import { ProviderLogo } from '../components/ProviderLogo'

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
        <div className="filter-line">
          <Segmented
            label="종류"
            value={type ?? ''}
            options={[['', '전체'], ['MOVIE', '영화'], ['TV', '드라마']]}
            onChange={(v) => set('type', v || undefined)}
          />
          <Segmented
            label="정렬"
            value={sort}
            options={[['POPULAR', '인기순'], ['QUALITY', '평점순'], ['LATEST', '최신순']]}
            onChange={(v) => set('sort', v === 'POPULAR' ? undefined : v)}
          />
        </div>
        <div className="filter-line" role="group" aria-label="OTT">
          <button className={`ott-chip all${!provider ? ' active' : ''}`} aria-pressed={!provider} onClick={() => set('provider', undefined)}>
            모든 OTT
          </button>
          {providers.map((p) => (
            <button
              key={p.id}
              className={`ott-chip${provider === p.id ? ' active' : ''}`}
              aria-pressed={provider === p.id}
              aria-label={p.name}
              title={p.name}
              onClick={() => set('provider', provider === p.id ? undefined : String(p.id))}
            >
              {p.logoPath || p.id === 97 ? <ProviderLogo id={p.id} name={p.name} logoPath={p.logoPath} size="w92" decorative /> : p.name}
            </button>
          ))}
        </div>
        <div className="genre-scroll" role="group" aria-label="장르">
          <Chip active={!genre} onClick={() => set('genre', undefined)}>모든 장르</Chip>
          {genres.data
            ?.filter((g) => g.count > 0)
            .map((g) => (
              <Chip key={g.code} active={genre === g.code} onClick={() => set('genre', genre === g.code ? undefined : g.code)}>
                {g.nameKo}
              </Chip>
            ))}
        </div>
      </nav>

      {titles.isError && <p className="notice">목록을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>}
      <ul className="grid">
        {items.map((t) => (
          <TitleCardView key={t.id} title={t} providerById={byId} showType={!type} />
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

function Segmented({ label, value, options, onChange }: {
  label: string
  value: string
  options: [string, string][]
  onChange: (value: string) => void
}) {
  return (
    <div className="segmented" role="group" aria-label={label}>
      {options.map(([v, text]) => (
        <button key={v} className={value === v ? 'active' : undefined} aria-pressed={value === v} onClick={() => onChange(v)}>
          {text}
        </button>
      ))}
    </div>
  )
}
