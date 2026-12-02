import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Ban, Heart } from 'lucide-react'
import { api, type Reaction } from '../api/client'

/** ❤️ 좋아요 / 🚫 관심 없음. 다시 누르면 취소. 추천에서 좋아요와 비슷한 작품을 올리고, 관심 없음은 뺀다. */
export function ReactionButtons({ id, reaction }: { id: number; reaction: Reaction | null }) {
  const client = useQueryClient()
  const mutation = useMutation({
    mutationFn: (next: Reaction | null) => api.react(id, next),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ['title', id] })
      client.invalidateQueries({ queryKey: ['reactions'] })
    },
  })
  const current = mutation.isPending ? mutation.variables : reaction
  const toggle = (r: Reaction) => mutation.mutate(current === r ? null : r)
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
