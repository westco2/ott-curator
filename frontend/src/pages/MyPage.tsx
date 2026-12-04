import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Ban, Check, ChevronRight, Heart, UserRound } from 'lucide-react'
import { Link } from 'react-router'
import { useState } from 'react'
import { api, type LibraryItem } from '../api/client'
import { ProviderLogo } from '../components/ProviderLogo'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'
import { useAuth } from '../components/useAuth'
import { LoginRequired } from '../components/UserMenu'

type Tab = 'liked' | 'watched' | 'disliked'
const TABS: { key: Tab; label: string; icon: typeof Heart; empty: string }[] = [
  { key: 'liked', label: '좋아요', icon: Heart, empty: '좋아요한 작품과 비슷한 작품을 추천해요. 아직 안 본 작품은 홈 "보고 싶어요" 줄에도 나와요.' },
  { key: 'watched', label: '봤어요', icon: Check, empty: '본 작품은 "나를 위한 추천"에서 빠지고, 좋아요도 했으면 홈 "다시 볼까요?" 줄에 나와요.' },
  { key: 'disliked', label: '관심 없음', icon: Ban, empty: '관심 없음 표시한 작품은 추천에서 빠지고, 다른 목록에서는 흐리게 보여요.' },
]

/** 내 목록: 구독 OTT 설정 + 좋아요 · 봤어요 · 관심 없음 (계정은 /account) */
export function MyPage() {
  const { user, ready } = useAuth()
  if (!ready) return null
  if (!user) return <LoginRequired what="좋아요 · 봤어요 · 관심 없음 표시와 구독 OTT는 사람마다 따로 저장돼요." />
  return <MyLibrary key={user.id} />
}

function MyLibrary() {
  const { user, isDemo } = useAuth()
  const library = useQuery({ queryKey: ['library'], queryFn: api.library })
  const [tab, setTab] = useState<Tab>('liked')
  const { byId } = useProviders()
  const items: LibraryItem[] = library.data?.[tab] ?? []
  return (
    <>
      <h1 className="browse-title">{user?.displayName}님의 목록</h1>
      <SubscriptionPicker />
      <div className="bf-top my-tabs-wrap">
        <div className="type-tabs my-tabs" role="tablist" aria-label="목록">
          {TABS.map(({ key, label, icon: Icon }) => (
            <button key={key} role="tab" aria-selected={tab === key} className={tab === key ? 'active' : undefined} onClick={() => setTab(key)}>
              <Icon size={15} aria-hidden /> {label}
              {library.isSuccess && <span className="tab-count">{library.data[key].length}</span>}
            </button>
          ))}
        </div>
      </div>
      {library.isError && <p className="notice">목록을 불러오지 못했습니다.</p>}
      {library.isSuccess && (
        items.length === 0
          ? <p className="empty-hint muted">{TABS.find((t) => t.key === tab)!.empty}</p>
          : <div className="result-line"><p><strong>{items.length.toLocaleString()}편</strong></p></div>
      )}
      <ul className="grid">
        {items.map((item) => (
          <TitleCardView key={item.title.id} title={item.title} providerById={byId} dimDisliked={tab !== 'disliked'} />
        ))}
      </ul>
      {isDemo && <p className="muted small demo-note">체험 계정이에요. 누른 표시는 매일 새벽 처음 상태로 돌아가요.</p>}
      <Link to="/account" className="account-row my-account-link">
        <UserRound size={18} aria-hidden /> 계정 관리 <ChevronRight size={18} className="muted" aria-hidden />
      </Link>
    </>
  )
}

/** 구독 OTT: 고르면 추천 · 채팅 추천 · 뜻으로 찾기가 이 OTT 작품만 보여준다. 아무것도 안 고르면 전체. */
function SubscriptionPicker() {
  const client = useQueryClient()
  const { providers } = useProviders()
  const subs = useQuery({ queryKey: ['subscriptions'], queryFn: api.subscriptions })
  const save = useMutation({
    mutationFn: api.setSubscriptions,
    onSuccess: (ids) => {
      client.setQueryData(['subscriptions'], ids)
      client.invalidateQueries({ queryKey: ['me-rows'] })
    },
  })
  const selected = new Set(save.isPending ? save.variables : subs.data ?? [])
  const toggle = (id: number) => {
    const next = new Set(selected)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    save.mutate([...next])
  }
  return (
    <section className="subs" aria-labelledby="subs-title">
      <div className="subs-head">
        <h2 id="subs-title">구독 중인 OTT</h2>
        <p className="muted small">
          {selected.size === 0
            ? '고르지 않으면 모든 OTT에서 추천해요'
            : `${selected.size}곳에서 볼 수 있는 작품만 추천해요`}
        </p>
      </div>
      <div className="scroll-row ott-row" role="group" aria-label="구독 중인 OTT">
        {providers.map((p) => {
          const on = selected.has(p.id)
          return (
            <button key={p.id} className={`ott-pick${on ? ' active' : ''}${selected.size > 0 && !on ? ' dim' : ''}`} aria-pressed={on}
              aria-label={p.name} title={p.name} onClick={() => toggle(p.id)}>
              {p.logoPath || p.id === 97 ? <ProviderLogo id={p.id} name={p.name} logoPath={p.logoPath} size="w92" decorative /> : p.name}
              {on && <span className="ott-check" aria-hidden><Check size={11} strokeWidth={3.5} /></span>}
            </button>
          )
        })}
      </div>
      {save.isError && <p className="error-text">저장하지 못했어요</p>}
    </section>
  )
}
