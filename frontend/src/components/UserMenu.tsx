import { useMutation } from '@tanstack/react-query'
import { Bookmark, LogOut } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { api } from '../api/client'
import { useAuth, useResetAfterAuth } from './useAuth'

/** 사람마다 다른 색 (이름 첫 글자 동그라미) */
const COLORS = ['#e5484d', '#4c9df0', '#30a46c', '#f5a524', '#8e4ec6', '#12a594', '#d6409f']
export const userColor = (id: number) => COLORS[(id - 1) % COLORS.length]

/** 상단 오른쪽: 로그인했으면 이름 동그라미(누르면 메뉴), 아니면 로그인 버튼 */
export function UserMenu() {
  const { user, ready } = useAuth()
  const [open, setOpen] = useState(false)
  const box = useRef<HTMLDivElement>(null)
  const navigate = useNavigate()
  const reset = useResetAfterAuth()
  const logout = useMutation({
    mutationFn: api.logout,
    onSuccess: async () => {
      setOpen(false)
      await reset()
      navigate('/')
    },
  })

  useEffect(() => {
    if (!open) return
    const close = (e: MouseEvent | KeyboardEvent) => {
      if (e instanceof KeyboardEvent ? e.key === 'Escape' : !box.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', close)
    document.addEventListener('keydown', close)
    return () => {
      document.removeEventListener('mousedown', close)
      document.removeEventListener('keydown', close)
    }
  }, [open])

  if (!ready) return <span className="user-slot" aria-hidden />
  if (!user) return <Link to="/login" className="login-link">로그인</Link>
  return (
    <div className="user-menu" ref={box}>
      <button className="avatar" style={{ background: userColor(user.id) }} aria-haspopup="menu" aria-expanded={open}
        aria-label={`${user.displayName} 메뉴`} onClick={() => setOpen((v) => !v)}>
        {[...user.displayName][0]}
      </button>
      {open && (
        <div className="user-dropdown" role="menu">
          <p className="user-name"><strong>{user.displayName}</strong> <span className="muted small">@{user.username}</span></p>
          <Link role="menuitem" to="/my" onClick={() => setOpen(false)}><Bookmark size={16} aria-hidden /> 내 목록 · 계정</Link>
          <button role="menuitem" onClick={() => logout.mutate()} disabled={logout.isPending}><LogOut size={16} aria-hidden /> 로그아웃</button>
        </div>
      )}
    </div>
  )
}

/** 로그인이 필요한 페이지에서 로그인 안 했을 때 */
export function LoginRequired({ what }: { what: string }) {
  return (
    <div className="login-required">
      <h1>로그인이 필요해요</h1>
      <p className="muted">{what}</p>
      <Link className="primary-button" to={`/login?next=${encodeURIComponent(location.pathname)}`}>로그인</Link>
    </div>
  )
}
