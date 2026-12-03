import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router'
import { api, type Sort, type TitleType } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'
import { ProviderLogo } from '../components/ProviderLogo'
import { ArrowDownUp, Check, ChevronDown, RotateCcw } from 'lucide-react'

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
    // 필터를 바꾸는 동안 이전 목록을 남겨 둬서 화면이 비었다가 맨 위로 튀지 않게
    placeholderData: keepPreviousData,
  })
  const items = titles.data?.pages.flatMap((p) => p.items) ?? []
  const total = titles.data?.pages[0]?.total ?? 0

  const filtered = provider != null || genre != null
  const providerName = provider != null ? byId.get(provider)?.name : undefined
  const genreName = genre != null ? genres.data?.find((g) => g.code === genre)?.nameKo : undefined

  return (
    <>
      <h1 className="browse-title">둘러보기</h1>
      <nav className="browse-filters" aria-label="필터">
        <div className="bf-top">
          <div className="type-tabs" role="group" aria-label="종류">
            {([['', '전체'], ['MOVIE', '영화'], ['TV', '드라마']] as const).map(([v, text]) => (
              <button key={v} className={(type ?? '') === v ? 'active' : undefined} aria-pressed={(type ?? '') === v}
                onClick={() => set('type', v || undefined)}>
                {text}
              </button>
            ))}
          </div>
          <label className="sort-select">
            <ArrowDownUp size={15} aria-hidden />
            <span className="sr-only">정렬</span>
            <select value={sort} onChange={(e) => set('sort', e.target.value === 'POPULAR' ? undefined : e.target.value)}>
              <option value="POPULAR">인기순</option>
              <option value="QUALITY">평점순</option>
              <option value="LATEST">최신순</option>
            </select>
            <ChevronDown size={15} aria-hidden />
          </label>
        </div>

        <div className="scroll-row ott-row" role="group" aria-label="OTT">
          <button className={`ott-all${provider == null ? ' active' : ''}`} aria-pressed={provider == null} onClick={() => set('provider', undefined)}>
            전체
          </button>
          {providers.map((p) => {
            const on = provider === p.id
            return (
              <button key={p.id} className={`ott-pick${on ? ' active' : ''}${provider != null && !on ? ' dim' : ''}`} aria-pressed={on}
                aria-label={p.name} title={p.name} onClick={() => set('provider', on ? undefined : String(p.id))}>
                {p.logoPath || p.id === 97 ? <ProviderLogo id={p.id} name={p.name} logoPath={p.logoPath} size="w92" decorative /> : p.name}
                {on && <span className="ott-check" aria-hidden><Check size={11} strokeWidth={3.5} /></span>}
              </button>
            )
          })}
        </div>

        <div className="scroll-row genre-row" role="group" aria-label="장르">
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

      <div className="result-line">
        <p>
          {titles.isSuccess && <strong>{total.toLocaleString()}편</strong>}
          {filtered && <span className="muted"> · {[providerName, genreName].filter(Boolean).join(' · ')}</span>}
        </p>
        {filtered && (
          <button className="reset" onClick={() => setParams((p) => { p.delete('provider'); p.delete('genre'); return p }, { replace: true })}>
            <RotateCcw size={13} aria-hidden /> 필터 초기화
          </button>
        )}
      </div>

      {titles.isError && <p className="notice">목록을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>}
      <ul className={`grid${titles.isPlaceholderData ? ' loading' : ''}`}>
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
