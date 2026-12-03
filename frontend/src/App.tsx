import { NavLink, Outlet, Route, Routes, Link, useLocation } from 'react-router'
import { useEffect } from 'react'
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
import { RecommendPage } from './pages/RecommendPage'
import { SearchPage } from './pages/SearchPage'
import { TitlePage } from './pages/TitlePage'

export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<HomePage />} />
        <Route path="browse" element={<BrowsePage />} />
        <Route path="search" element={<SearchPage />} />
        <Route path="recommend" element={<RecommendPage />} />
        <Route path="my" element={<MyPage />} />
        <Route path="login" element={<LoginPage />} />
        <Route path="signup" element={<SignupPage />} />
        <Route path="title/:id" element={<TitlePage />} />
        <Route path="*" element={<p className="notice">없는 페이지입니다.</p>} />
      </Route>
    </Routes>
  )
}

function Layout() {
  const { pathname } = useLocation()
  useEffect(() => {
    // 최신 브라우저는 scrollTo가 Promise를 돌려주므로 화살표 함수로 바로 반환하면 안 된다
    window.scrollTo(0, 0)
  }, [pathname])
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
