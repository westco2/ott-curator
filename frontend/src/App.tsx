import { NavLink, Outlet, Route, Routes, Link, useLocation } from 'react-router'
import { useEffect } from 'react'
import { Clapperboard } from 'lucide-react'
import { ErrorBoundary } from './components/ErrorBoundary'
import { SearchBar } from './components/SearchBar'
import { BrowsePage } from './pages/BrowsePage'
import { HomePage } from './pages/HomePage'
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
          <Link to="/" className="logo" aria-label="OTT Curator 홈"><Clapperboard size={22} aria-hidden /><span>OTT Curator</span></Link>
          <nav className="nav">
            <NavLink to="/" end>홈</NavLink>
            <NavLink to="/browse">둘러보기</NavLink>
            <NavLink to="/recommend">추천받기</NavLink>
          </nav>
          <SearchBar />
        </div>
      </header>
      <main className="app">
        <ErrorBoundary key={pathname}>
          <Outlet />
        </ErrorBoundary>
      </main>
      <footer className="footer muted">
        <p><strong>OTT Curator</strong> · 개인 비상업 프로젝트</p>
        <p>
          This product uses the TMDB API but is not endorsed or certified by TMDB. · Watch provider data by JustWatch.
          · Ratings courtesy of IMDb (non-commercial use). · Awards data from Wikidata (CC0). · Netflix Top 10 from top10.netflix.com.
        </p>
      </footer>
    </>
  )
}
