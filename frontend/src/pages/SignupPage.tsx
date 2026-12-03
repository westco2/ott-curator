import { useMutation } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { Logo } from '../components/Logo'
import { useResetAfterAuth } from '../components/useAuth'
import { safeNext } from './LoginPage'

/** 가족 가입: 초대 코드가 있어야 한다. 가입하면 바로 로그인 */
export function SignupPage() {
  const [params] = useSearchParams()
  const next = safeNext(params.get('next'))
  const navigate = useNavigate()
  const reset = useResetAfterAuth()
  const [form, setForm] = useState({ inviteCode: '', username: '', displayName: '', password: '' })
  const set = (key: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [key]: e.target.value })
  const signup = useMutation({
    mutationFn: async () => {
      await api.signup(form)
      await api.login(form.username, form.password, true)
    },
    onSuccess: async () => {
      await reset()
      navigate(next, { replace: true })
    },
  })
  return (
    <div className="auth-page">
      <form className="auth-card" onSubmit={(e) => { e.preventDefault(); signup.mutate() }}>
        <div className="auth-logo" aria-hidden><Logo /></div>
        <h1>가족 가입</h1>
        <p className="muted small">가족끼리 쓰는 사이트라 초대 코드가 있어야 가입할 수 있어요. 좋아요 · 추천은 사람마다 따로예요.</p>
        <label>초대 코드<input value={form.inviteCode} onChange={set('inviteCode')} required autoFocus autoComplete="off" /></label>
        <label>
          아이디
          <input value={form.username} onChange={set('username')} required autoComplete="username" autoCapitalize="none"
            pattern="[a-zA-Z0-9_]{3,20}" title="영어 · 숫자 · _ 로 3~20자" />
          <span className="hint">영어 · 숫자 · _ 로 3~20자</span>
        </label>
        <label>
          이름
          <input value={form.displayName} onChange={set('displayName')} required maxLength={20} placeholder="예: 엄마" />
        </label>
        <label>
          비밀번호
          <input type="password" value={form.password} onChange={set('password')} required minLength={8} autoComplete="new-password" />
          <span className="hint">8자 이상</span>
        </label>
        {signup.isError && <p className="error-text" role="alert">{signup.error.message}</p>}
        <button className="primary-button" disabled={signup.isPending}>{signup.isPending ? '가입 중…' : '가입하고 시작하기'}</button>
        <p className="muted small">이미 계정이 있나요? <Link to={`/login?next=${encodeURIComponent(next)}`}>로그인</Link></p>
      </form>
    </div>
  )
}
