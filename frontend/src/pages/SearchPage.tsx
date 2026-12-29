import { useQuery } from '@tanstack/react-query'
import { Sparkles } from 'lucide-react'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api, type TitleCard } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'
import { useAuth } from '../components/useAuth'

/**
 * 검색: 제목 검색(한글 · 원제 · 영어 제목 · 초성)과 뜻으로 찾기(임베딩)를 함께 보여준다.
 * 검색어로 시작하는 제목이 있으면("money heist" · "종이의 집") 제목으로 찾은 작품을 먼저 보여 준다.
 * 그런 제목이 없는데 문장처럼 보이거나(두 낱말 이상, "무서운 영화") 제목으로 찾은 작품이 없으면 뜻으로 찾은 작품을 먼저.
 */
export function SearchPage() {
  const [params] = useSearchParams()
  const q = params.get('q')?.trim() ?? ''
  const { byId } = useProviders()
  const { user, ready } = useAuth()
  const subs = useQuery({ queryKey: ['subscriptions'], queryFn: api.subscriptions, enabled: user != null })
  const [mineChoice, setMine] = useState<boolean | null>(null)
  const mine = mineChoice ?? (subs.data?.length ?? 0) > 0
  const byTitle = useQuery({ queryKey: ['search', q], queryFn: () => api.search(q, 60), enabled: q.length > 0 })
  const byMeaning = useQuery({
    queryKey: ['semantic', q, mine],
    queryFn: () => api.semantic(q, mine),
    enabled: q.length >= 2 && ready && (user == null || subs.isFetched),
    staleTime: 5 * 60_000,
  })

  const sentence = q.split(/\s+/).length >= 2
  const best = byTitle.data?.[0]   // 서버가 정확히 같은 제목 → 앞부분이 같은 제목 순으로 준다
  const titleFirst = best != null && (!sentence || startsWith(best, q))
  const titleIds = new Set(byTitle.data?.map((t) => t.id))

  const titleSection = (
    <section key="title" className="search-section" aria-labelledby="by-title">
      <h2 id="by-title">제목으로 찾은 작품 <span className="muted">{byTitle.isSuccess ? `${byTitle.data.length}${byTitle.data.length === 60 ? '+' : ''}` : ''}</span></h2>
      {byTitle.isError && <p className="notice">검색하지 못했습니다.</p>}
      {byTitle.isSuccess && byTitle.data.length === 0 && (
        <p className="muted small">제목이 일치하는 작품이 없어요. 띄어쓰기 없이, 영어 제목이나 초성(예: ㄱㅅㅊ)으로도 찾을 수 있어요.</p>
      )}
      <ul className="grid">
        {byTitle.data?.map((t) => <TitleCardView key={t.id} title={t} providerById={byId} />)}
      </ul>
    </section>
  )
  const meaningSection = q.length >= 2 && (
    <section key="meaning" className="search-section" aria-labelledby="by-meaning">
      <div className="search-section-head">
        <h2 id="by-meaning"><Sparkles size={18} aria-hidden /> 뜻으로 찾은 작품</h2>
        <p className="muted small">줄거리 · 분위기 · 출연진이 검색어와 가까운 순서예요. “비 오는 날 잔잔한 영화”처럼 문장으로 찾아도 돼요.</p>
        {(subs.data?.length ?? 0) > 0 && (
          <label className="check">
            <input type="checkbox" checked={mine} onChange={(e) => setMine(e.target.checked)} /> 구독 중인 OTT만
          </label>
        )}
      </div>
      {byMeaning.isPending && <div className="row-skeleton" aria-label="뜻으로 찾는 중" />}
      {byMeaning.isError && <p className="notice">뜻으로 찾지 못했습니다. 로컬 Ollama(bge-m3)가 켜져 있는지 확인하세요.</p>}
      {byMeaning.isSuccess && byMeaning.data.length === 0 && <p className="muted small">아직 작품 임베딩이 없어요. 관리 API로 titleEmbedJob을 실행하세요.</p>}
      <ul className="grid">
        {byMeaning.data?.filter((h) => titleFirst ? !titleIds.has(h.title.id) : true).map((h) => (
          <TitleCardView key={h.title.id} title={h.title} providerById={byId} />
        ))}
      </ul>
    </section>
  )

  return (
    <>
      <div className="page-head">
        <h1>“{q}” 검색 결과</h1>
      </div>
      {/* 차례는 제목 검색 결과를 봐야 정해진다. 먼저 그리면 결과가 온 순간 위아래가 뒤바뀌므로 그때까지 자리만 잡아 둔다 */}
      {byTitle.isLoading
        ? <div className="row-skeleton" aria-label="찾는 중" />
        : titleFirst ? [titleSection, meaningSection] : [meaningSection, titleSection]}
    </>
  )
}

/** 한글 제목 · 원제 · 영어 제목 중 하나가 검색어로 시작하는가 (띄어쓰기 · 기호 · 대소문자 무시) */
function startsWith(title: TitleCard, q: string) {
  const plain = (s: string | null) => (s ?? '').normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
  return [title.titleKo, title.originalTitle, title.titleEn].some((name) => plain(name).startsWith(plain(q)))
}
