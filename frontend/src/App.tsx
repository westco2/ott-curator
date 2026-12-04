import { NavLink, Outlet, Route, Routes, Link, useLocation, useNavigationType } from 'react-router'
import { useEffect, useLayoutEffect, useRef } from 'react'
import { Bookmark, Compass, House, Sparkles } from 'lucide-react'
import { ErrorBoundary } from './components/ErrorBoundary'
import { Logo } from './components/Logo'
import { SearchBar } from './components/SearchBar'
import { BrowsePage } from './pages/BrowsePage'
import { HomePage } from './pages/HomePage'
import { LoginPage } from './pages/LoginPage'
import { SignupPage } from './pages/SignupPage'
import { UserMenu } from './components/UserMenu'
import { MyPage } from './pages/MyPage'
import { AccountPage } from './pages/AccountPage'
import { PersonPage } from './pages/PersonPage'
import { RecommendPage } from './pages/RecommendPage'
import { SearchPage } from './pages/SearchPage'
import { TitlePage } from './pages/TitlePage'
import { Toaster } from './components/Toaster'
import { MarkSheet } from './components/MarkSheet'

export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<HomePage />} />
        <Route path="browse" element={<BrowsePage />} />
        <Route path="search" element={<SearchPage />} />
        <Route path="recommend" element={<RecommendPage />} />
        <Route path="my" element={<MyPage />} />
        <Route path="account" element={<AccountPage />} />
        <Route path="login" element={<LoginPage />} />
        <Route path="signup" element={<SignupPage />} />
        <Route path="title/:id" element={<TitlePage />} />
        <Route path="person/:id" element={<PersonPage />} />
        <Route path="*" element={<p className="notice">없는 페이지입니다.</p>} />
      </Route>
    </Routes>
  )
}

function Layout() {
  const { pathname } = useLocation()
  useScrollMemory()
  return (
    <>
      <header className="topbar">
        <div className="topbar-inner">
          <Link to="/" className="logo" aria-label="오늘 뭐 볼까? 홈"><Logo /></Link>
          <nav className="nav">
            <NavLink to="/" end>홈</NavLink>
            <NavLink to="/browse">둘러보기</NavLink>
            <NavLink to="/recommend">추천받기</NavLink>
          </nav>
          <SearchBar />
          <UserMenu />
        </div>
      </header>
      <main className="app">
        <ErrorBoundary key={pathname}>
          <Outlet />
        </ErrorBoundary>
      </main>
      {/* 휴대폰: 상단 메뉴 대신 아래 탭 (홈 화면 앱처럼 엄지로 누르기 쉽게) */}
      <nav className="tabbar" aria-label="주요 메뉴">
        <NavLink to="/" end><House size={22} aria-hidden /><span>홈</span></NavLink>
        <NavLink to="/browse"><Compass size={22} aria-hidden /><span>둘러보기</span></NavLink>
        <NavLink to="/recommend"><Sparkles size={22} aria-hidden /><span>추천받기</span></NavLink>
        <NavLink to="/my"><Bookmark size={22} aria-hidden /><span>내 목록</span></NavLink>
      </nav>
      <MarkSheet />
      <Toaster />
      <footer className="footer muted">
        <p><strong>오늘 뭐 볼까?</strong> · 여러 OTT의 작품을 한곳에서 모아 보는 개인 비상업 프로젝트</p>
        <p>
          This product uses the TMDB API but is not endorsed or certified by TMDB. · Watch provider data by JustWatch.
          · Ratings courtesy of IMDb (non-commercial use). · Awards data from Wikidata (CC0). · Netflix Top 10 from top10.netflix.com.
        </p>
      </footer>
    </>
  )
}

/** 페이지(주소 기록)마다 스크롤 위치를 기억해 두는 곳 */
const scrollPositions = new Map<string, number>()

/**
 * 새 페이지로 가면 맨 위에서 시작하고, 뒤로 · 앞으로 가기면 떠날 때 보던 위치로 돌아온다.
 * 목록이 다시 그려지는 동안은 페이지가 짧아 원하는 위치까지 못 내려가므로, 길어질 때까지 잠깐(최대 1.5초) 다시 시도한다.
 */
function useScrollMemory() {
  const location = useLocation()
  const navType = useNavigationType()
  const key = useRef(location.key)
  const url = useRef(location.pathname + location.search)

  useEffect(() => {
    history.scrollRestoration = 'manual'
    let frame = 0
    const onScroll = () => {
      cancelAnimationFrame(frame)
      frame = requestAnimationFrame(() => scrollPositions.set(key.current, window.scrollY))
    }
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  useLayoutEffect(() => {
    const previous = key.current
    const previousUrl = url.current
    key.current = location.key
    url.current = location.pathname + location.search
    // 필터를 바꿀 때처럼 같은 페이지에서 조건만 바꾸는 경우(replace)는 스크롤을 건드리지 않는다.
    // 같은 주소를 다시 누른 경우(홈에서 홈)도 라우터가 replace로 처리하지만, 이건 처음으로 돌아가야 한다
    if (navType === 'REPLACE' && previousUrl !== url.current) {
      scrollPositions.set(location.key, scrollPositions.get(previous) ?? window.scrollY)
      return
    }
    const target = navType === 'POP' ? scrollPositions.get(location.key) ?? 0 : 0
    // 최신 브라우저는 scrollTo가 Promise를 돌려주므로 화살표 함수로 바로 반환하면 안 된다
    window.scrollTo(0, target)
    if (target === 0) return
    // 돌아온 직후에는 카드 크기 계산 · 이미지 등으로 위쪽 높이가 몇 번 바뀌어 위치가 밀린다 (휴대폰에서 특히).
    // 그래서 1.5초 동안은 위치가 어긋날 때마다 다시 맞춘다. 사용자가 직접 스크롤하면 바로 그만둔다.
    const until = performance.now() + 1500
    let frame = 0
    const keep = () => {
      if (performance.now() > until) return
      if (Math.abs(window.scrollY - target) >= 2) window.scrollTo(0, target)
      frame = requestAnimationFrame(keep)
    }
    frame = requestAnimationFrame(keep)
    // 사용자가 직접 위아래로 스크롤할 때만 그만둔다.
    // 맥 트랙패드로 두 손가락 쓸어 뒤로 가면 가로 휠 · 관성이 돌아온 뒤에도 이어지고, Cmd+[ 같은 단축키도 키 입력이라 이걸로 멈추면 안 된다
    const SCROLL_KEYS = new Set(['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Home', 'End', ' '])
    const startedAt = performance.now()
    const stop = () => cancelAnimationFrame(frame)
    const onWheel = (e: WheelEvent) => {
      if (performance.now() - startedAt > 300 && Math.abs(e.deltaY) > Math.abs(e.deltaX)) stop()
    }
    const onKey = (e: KeyboardEvent) => {
      if (SCROLL_KEYS.has(e.key) && !e.metaKey && !e.altKey && !e.ctrlKey) stop()
    }
    window.addEventListener('wheel', onWheel, { passive: true })
    // 아이폰은 화면 가장자리를 밀어 뒤로 가면 손가락 움직임이 돌아온 페이지에도 잠깐 이어진다 → 처음 0.3초는 무시
    const onTouch = () => {
      if (performance.now() - startedAt > 300) stop()
    }
    window.addEventListener('touchmove', onTouch, { passive: true })
    window.addEventListener('keydown', onKey)
    return () => {
      stop()
      window.removeEventListener('wheel', onWheel)
      window.removeEventListener('touchmove', onTouch)
      window.removeEventListener('keydown', onKey)
    }
  }, [location.key, location.pathname, location.search, navType])
}
