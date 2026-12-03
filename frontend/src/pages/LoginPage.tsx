import { useMutation } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { Logo } from '../components/Logo'
import { useAuth, useResetAfterAuth } from '../components/useAuth'

/** 다른 사이트로 튕겨 나가지 않게 우리 사이트 안 경로만 허용 */
export const safeNext = (next: string | null) => (next && next.startsWith('/') && !next.startsWith('//') ? next : '/')

export function LoginPage() {
  const [params] = useSearchParams()
  const next = safeNext(params.get('next'))
  const navigate = useNavigate()
  const reset = useResetAfterAuth()
  const { signupOpen } = useAuth()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [remember, setRemember] = useState(true)
  const login = useMutation({
    mutationFn: () => api.login(username, password, remember),
    onSuccess: async () => {
      await reset()
      navigate(next, { replace: true })
    },
  })
  return (
    <div className="auth-page">
      <form className="auth-card" onSubmit={(e) => { e.preventDefault(); login.mutate() }}>
        <div className="auth-logo" aria-hidden><Logo /></div>
        <h1>로그인</h1>
        <p className="muted small">로그인하면 좋아요 · 보고 싶어요가 저장되고, 내 취향에 맞춰 골라 드려요.</p>
        <label>
          아이디
          <input value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" autoCapitalize="none" required autoFocus />
        </label>
        <label>
          비밀번호
          <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
        </label>
        <label className="check">
          <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} /> 로그인 상태 유지 (90일)
        </label>
        {login.isError && <p className="error-text" role="alert">{login.error.message}</p>}
        <button className="primary-button" disabled={login.isPending}>{login.isPending ? '로그인 중…' : '로그인'}</button>
        {signupOpen && <p className="muted small">처음이신가요? <Link to={`/signup?next=${encodeURIComponent(next)}`}>초대 코드로 가입하기</Link></p>}
      </form>
    </div>
  )
}
