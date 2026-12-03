import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Ban, Bookmark, Check, Heart } from 'lucide-react'
import { api, type Reaction } from '../api/client'
import { useAuth, useLoginRedirect } from './useAuth'

/** 내 표시가 바뀌면 다시 불러올 것들 */
export const PERSONAL_KEYS = [['reactions'], ['me-rows'], ['library']]

/** ❤️ 좋아요 / 🚫 관심 없음. 다시 누르면 취소. 추천에서 좋아요와 비슷한 작품을 올리고, 관심 없음은 뺀다. */
export function ReactionButtons({ id, reaction }: { id: number; reaction: Reaction | null }) {
  const client = useQueryClient()
  const mutation = useMutation({
    mutationFn: (next: Reaction | null) => api.react(id, next),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ['title', id] })
      PERSONAL_KEYS.forEach((queryKey) => client.invalidateQueries({ queryKey }))
    },
  })
  const { user } = useAuth()
  const toLogin = useLoginRedirect()
  const current = mutation.isPending ? mutation.variables : reaction
  const toggle = (r: Reaction) => (user ? mutation.mutate(current === r ? null : r) : toLogin())
  return (
    <div className="reactions" role="group" aria-label="내 취향 표시">
      <button
        className={`reaction like${current === 'LIKE' ? ' on' : ''}`}
        aria-pressed={current === 'LIKE'}
        onClick={() => toggle('LIKE')}
      >
        <Heart size={18} fill={current === 'LIKE' ? 'currentColor' : 'none'} aria-hidden /> 좋아요
      </button>
      <button
        className={`reaction dislike${current === 'DISLIKE' ? ' on' : ''}`}
        aria-pressed={current === 'DISLIKE'}
        onClick={() => toggle('DISLIKE')}
      >
        <Ban size={18} aria-hidden /> 관심 없음
      </button>
      {mutation.isError && <span className="error-text">저장하지 못했어요</span>}
    </div>
  )
}

/**
 * 보고 싶어요 · 봤어요. 둘은 따로라서 본 작품도 "보고 싶어요"에 담을 수 있다 (= 다시 보기).
 * 봤어요 표시한 작품은 "나를 위한 추천"에서만 빠지고, ❤️도 했으면 "다시 볼까요?" 줄에 나온다.
 */
export function WatchButtons({ id, inWatchlist, watchedAt }: { id: number; inWatchlist: boolean; watchedAt: string | null }) {
  const client = useQueryClient()
  const done = () => {
    client.invalidateQueries({ queryKey: ['title', id] })
    PERSONAL_KEYS.forEach((queryKey) => client.invalidateQueries({ queryKey }))
  }
  const list = useMutation({ mutationFn: (on: boolean) => api.watchlist(id, on), onSuccess: done })
  const seen = useMutation({ mutationFn: (on: boolean) => api.watched(id, on), onSuccess: done })
  const { user } = useAuth()
  const toLogin = useLoginRedirect()
  const listed = list.isPending ? list.variables : inWatchlist
  const watched = seen.isPending ? seen.variables : watchedAt != null
  return (
    <div className="reactions" role="group" aria-label="보기 기록">
      <button className={`reaction list${listed ? ' on' : ''}`} aria-pressed={listed} onClick={() => (user ? list.mutate(!listed) : toLogin())}>
        <Bookmark size={18} fill={listed ? 'currentColor' : 'none'} aria-hidden /> {watched ? '다시 보고 싶어요' : '보고 싶어요'}
      </button>
      <button
        className={`reaction seen${watched ? ' on' : ''}`}
        aria-pressed={watched}
        onClick={() => (user ? seen.mutate(!watched) : toLogin())}
        title={watchedAt ? `${watchedAt.slice(0, 10)}에 표시` : undefined}
      >
        <Check size={18} aria-hidden /> 봤어요
      </button>
      {(list.isError || seen.isError) && <span className="error-text">저장하지 못했어요</span>}
    </div>
  )
}
