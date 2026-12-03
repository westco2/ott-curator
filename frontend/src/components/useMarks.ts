import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, type Marks } from '../api/client'
import { useAuth, useLoginRedirect } from './useAuth'

/** 내 표시가 바뀌면 다시 불러올 것들 */
export const PERSONAL_KEYS = [['marks'], ['reactions'], ['me-rows'], ['library']]

const EMPTY: Marks = { liked: [], disliked: [], watched: [] }

type MarkSets = { liked: Set<number>; disliked: Set<number>; watched: Set<number> }
const toSets = (m: Marks): MarkSets => ({ liked: new Set(m.liked), disliked: new Set(m.disliked), watched: new Set(m.watched) })
const NO_MARKS = toSets(EMPTY)

/**
 * 내 표시 전체 (작품 id 집합). 로그인 안 했으면 비어 있다.
 * 홈에는 카드가 수백 장이라, 집합은 데이터가 바뀔 때만 한 번 만든다 (select 결과는 react-query가 기억한다)
 */
export function useMarks(): MarkSets {
  const { user } = useAuth()
  const marks = useQuery({ queryKey: ['marks'], queryFn: api.marks, enabled: user != null, staleTime: 60_000, select: toSets })
  return (user && marks.data) || NO_MARKS
}

type Change = { kind: 'reaction'; value: 'LIKE' | 'DISLIKE' | null } | { kind: 'watched'; value: boolean }

/**
 * 한 작품의 표시: 좋아요 · 관심 없음(둘 중 하나) + 봤어요(따로). 다시 누르면 취소.
 * 누르는 즉시 화면에 반영하고(낙관적 갱신), 실패하면 되돌린다. 로그인 안 했으면 로그인 화면으로.
 */
export function useMarkActions(id: number) {
  const client = useQueryClient()
  const { user } = useAuth()
  const toLogin = useLoginRedirect()
  const { liked, disliked, watched } = useMarks()
  const mutation = useMutation({
    mutationFn: (c: Change) => (c.kind === 'reaction' ? api.react(id, c.value) : api.watched(id, c.value)),
    onMutate: async (c) => {
      await client.cancelQueries({ queryKey: ['marks'] })
      const before = client.getQueryData<Marks>(['marks'])
      client.setQueryData<Marks>(['marks'], (m = EMPTY) => {
        const without = (ids: number[]) => ids.filter((x) => x !== id)
        if (c.kind === 'watched') return { ...m, watched: c.value ? [...without(m.watched), id] : without(m.watched) }
        return {
          ...m,
          liked: c.value === 'LIKE' ? [...without(m.liked), id] : without(m.liked),
          disliked: c.value === 'DISLIKE' ? [...without(m.disliked), id] : without(m.disliked),
        }
      })
      return { before }
    },
    onError: (_e, _c, ctx) => client.setQueryData(['marks'], ctx?.before),
    onSettled: () => {
      client.invalidateQueries({ queryKey: ['title', id] })
      PERSONAL_KEYS.forEach((queryKey) => client.invalidateQueries({ queryKey }))
    },
  })
  const isLiked = liked.has(id)
  const isDisliked = disliked.has(id)
  const isWatched = watched.has(id)
  const run = (c: Change) => (user ? mutation.mutate(c) : toLogin())
  return {
    liked: isLiked,
    disliked: isDisliked,
    watched: isWatched,
    failed: mutation.isError,
    toggleLike: () => run({ kind: 'reaction', value: isLiked ? null : 'LIKE' }),
    toggleDislike: () => run({ kind: 'reaction', value: isDisliked ? null : 'DISLIKE' }),
    toggleWatched: () => run({ kind: 'watched', value: !isWatched }),
  }
}
