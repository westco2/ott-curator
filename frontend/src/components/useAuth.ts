import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useLocation, useNavigate } from 'react-router'
import { api } from '../api/client'

/** 로그인 상태. user가 null이면 로그인 안 함 */
export function useAuth() {
  const me = useQuery({ queryKey: ['me'], queryFn: api.me, staleTime: 5 * 60_000 })
  const user = me.data?.user ?? null
  return {
    user,
    signupOpen: me.data?.signupOpen ?? false,
    demoAvailable: me.data?.demoAvailable ?? false,
    /** 포트폴리오 방문자용 체험 계정 */
    isDemo: user?.username === 'demo',
    ready: me.isSuccess || me.isError,
  }
}

/** 로그인이 필요한 동작을 하려 할 때: 로그인 화면으로 보내고, 끝나면 지금 화면으로 돌아온다 */
export function useLoginRedirect() {
  const navigate = useNavigate()
  const location = useLocation()
  return () => navigate(`/login?next=${encodeURIComponent(location.pathname + location.search)}`)
}

/** 로그인 · 로그아웃 뒤: 사람마다 다른 데이터(표시 · 추천 · 상세의 내 표시)를 모두 다시 받는다 */
export function useResetAfterAuth() {
  const client = useQueryClient()
  return async () => {
    await client.resetQueries()
  }
}
