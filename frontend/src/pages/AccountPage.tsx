import { useMutation } from '@tanstack/react-query'
import { Bookmark, ChevronRight, LogOut } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { api } from '../api/client'
import { useAuth, useResetAfterAuth } from '../components/useAuth'
import { LoginRequired } from '../components/UserMenu'
import { userColor } from '../components/userColor'

/** 계정 관리: 내 정보 · 비밀번호 바꾸기 · 로그아웃 (내 목록과 분리) */
export function AccountPage() {
  const { user, ready, isDemo } = useAuth()
  if (!ready) return null
  if (!user) return <LoginRequired what="계정 정보와 비밀번호는 로그인한 뒤에 바꿀 수 있어요." />
  return (
    <div className="account-page">
      <h1 className="browse-title">계정 관리</h1>
      <section className="account-card" aria-label="내 정보">
        <span className="avatar large" style={{ background: userColor(user.id) }} aria-hidden>{[...user.displayName][0]}</span>
        <div>
          <p className="account-name">{user.displayName}</p>
          <p className="muted small">@{user.username}{isDemo ? ' · 체험 계정' : ''}</p>
        </div>
      </section>
      <Link to="/my" className="account-row">
        <Bookmark size={18} aria-hidden /> 내 목록 · 구독 OTT <ChevronRight size={18} className="muted" aria-hidden />
      </Link>
      {isDemo
        ? <p className="muted small demo-note">체험 계정은 비밀번호를 바꿀 수 없어요. 누른 표시는 매일 새벽 처음 상태로 돌아가요.</p>
        : <PasswordForm />}
      <Logout />
    </div>
  )
}

function PasswordForm() {
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const change = useMutation({
    mutationFn: () => api.changePassword(current, next),
    onSuccess: () => {
      setCurrent('')
      setNext('')
    },
  })
  return (
    <section className="account" aria-labelledby="password-title">
      <h2 id="password-title">비밀번호 바꾸기</h2>
      <form className="password-form" onSubmit={(e) => { e.preventDefault(); change.mutate() }}>
        <input type="password" placeholder="현재 비밀번호" value={current} onChange={(e) => setCurrent(e.target.value)} autoComplete="current-password" required aria-label="현재 비밀번호" />
        <input type="password" placeholder="새 비밀번호 (8자 이상)" value={next} onChange={(e) => setNext(e.target.value)} autoComplete="new-password" minLength={8} required aria-label="새 비밀번호" />
        <button className="secondary-button" disabled={change.isPending}>비밀번호 바꾸기</button>
      </form>
      {change.isSuccess && <p className="small" role="status">비밀번호를 바꿨어요.</p>}
      {change.isError && <p className="error-text" role="alert">{change.error.message}</p>}
    </section>
  )
}

function Logout() {
  const navigate = useNavigate()
  const reset = useResetAfterAuth()
  const logout = useMutation({
    mutationFn: api.logout,
    onSuccess: async () => {
      await reset()
      navigate('/')
    },
  })
  return (
    <section className="account">
      <button className="secondary-button logout-button" onClick={() => logout.mutate()} disabled={logout.isPending}>
        <LogOut size={16} aria-hidden /> 로그아웃
      </button>
    </section>
  )
}
