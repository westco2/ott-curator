import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Heart, X } from 'lucide-react'
import { useState } from 'react'
import { api, TMDB_IMAGE } from '../api/client'
import { Link } from 'react-router'
import { Row } from './Row'
import { useAuth } from './useAuth'

const DISMISS_KEY = 'starter-dismissed'

/**
 * 홈 맨 위 개인 줄: 보고 싶어요 · 나를 위한 추천 · ‘○○’ 좋아하셨다면 · 다시 볼까요?
 * ❤️가 3편보다 적으면 대신 "좋아하는 작품 고르기" 카드를 보여준다 (닫을 수 있음).
 */
export function PersonalRows() {
  const { user, ready } = useAuth()
  if (!ready) return null
  if (!user) return <LoginPrompt />
  return <MyRows key={user.id} userId={user.id} />
}

/** 로그인 안 했을 때 홈에 보이는 한 줄 안내 */
function LoginPrompt() {
  return (
    <section className="login-prompt">
      <div>
        <strong>내 취향에 맞춘 줄을 보려면 로그인하세요</strong>
        <p className="muted small">좋아요한 작품과 비슷한 작품, 보고 싶어요 목록, 다시 볼 작품을 홈 맨 위에 모아 드려요.</p>
      </div>
      <Link className="primary-button" to="/login">로그인</Link>
    </section>
  )
}

function MyRows({ userId }: { userId: number }) {
  const rows = useQuery({ queryKey: ['me-rows'], queryFn: api.personalRows, staleTime: 60_000 })
  const dismissKey = `${DISMISS_KEY}.${userId}`
  const [dismissed, setDismissed] = useState(() => localStorage.getItem(dismissKey) === '1')
  if (!rows.isSuccess) return null
  const { coldStart, likeCount, minLikes } = rows.data
  return (
    <>
      {coldStart && !dismissed && (
        <Starter likeCount={likeCount} minLikes={minLikes} onClose={() => {
          localStorage.setItem(dismissKey, '1')
          setDismissed(true)
        }} />
      )}
      {rows.data.rows.map((row) => (
        <Row key={row.key} row={row} />
      ))}
    </>
  )
}

function Starter({ likeCount, minLikes, onClose }: { likeCount: number; minLikes: number; onClose: () => void }) {
  const client = useQueryClient()
  // 목록은 처음 받은 그대로 둔다 (❤️ 누른 작품이 서버 목록에서 빠져도 화면에서 사라지지 않게)
  const starter = useQuery({ queryKey: ['starter'], queryFn: api.starter, staleTime: Infinity })
  const [liked, setLiked] = useState<Set<number>>(new Set())
  const react = useMutation({
    mutationFn: ({ id, on }: { id: number; on: boolean }) => api.react(id, on ? 'LIKE' : null),
    onMutate: ({ id, on }) => setLiked((s) => {
      const next = new Set(s)
      if (on) next.add(id)
      else next.delete(id)
      return next
    }),
    onSettled: () => {
      client.invalidateQueries({ queryKey: ['me-rows'] })
      client.invalidateQueries({ queryKey: ['reactions'] })
      client.invalidateQueries({ queryKey: ['marks'] })
    },
  })
  const count = Math.max(likeCount, liked.size)
  return (
    <section className="starter" aria-labelledby="starter-title">
      <header>
        <div>
          <h2 id="starter-title">좋아하는 작품을 골라 주세요</h2>
          <p className="muted">
            마음에 드는 작품을 {minLikes}편 이상 고르면 취향에 맞는 작품을 홈에 골라 드려요.
            <span className="starter-count"> {Math.min(count, minLikes)} / {minLikes}</span>
          </p>
        </div>
        <button className="icon-button" onClick={onClose} aria-label="닫기"><X size={20} aria-hidden /></button>
      </header>
      {starter.isSuccess && (
        <ul className="starter-grid">
          {starter.data.map((t) => {
            const on = liked.has(t.id)
            const name = t.titleKo ?? t.originalTitle ?? ''
            return (
              <li key={t.id}>
                <button
                  className={`starter-card${on ? ' on' : ''}`}
                  aria-pressed={on}
                  aria-label={`${name} 좋아요`}
                  onClick={() => react.mutate({ id: t.id, on: !on })}
                >
                  {t.posterPath && <img src={`${TMDB_IMAGE}/w185${t.posterPath}`} alt="" loading="lazy" />}
                  <span className="starter-heart" aria-hidden><Heart size={22} fill={on ? 'currentColor' : 'none'} /></span>
                  <span className="starter-name">{name}</span>
                </button>
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}
