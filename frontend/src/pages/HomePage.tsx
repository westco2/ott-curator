import { useInfiniteQuery } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { api } from '../api/client'
import { Hero } from '../components/Hero'
import { Row } from '../components/Row'
import { PersonalRows } from '../components/PersonalRows'

const PAGE = 6

/**
 * 홈: 대표 작품 + 개인 줄(보고 싶어요 · 나를 위한 추천 …) + 가로 줄들. 줄은 6개씩 받아 오고, 맨 아래에 가까워지면 다음 6개를 이어서 불러온다.
 * 화면 밖 줄은 CSS content-visibility로 그리기를 미뤄 줄이 많아도 스크롤이 무겁지 않다.
 */
export function HomePage() {
  const home = useInfiniteQuery({
    queryKey: ['home'],
    queryFn: ({ pageParam }) => api.home(pageParam, PAGE),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (last.hasMore ? pages.reduce((n, p) => n + p.rows.length, 0) : undefined),
    staleTime: 5 * 60_000,
  })
  const sentinel = useRef<HTMLDivElement>(null)
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = home

  useEffect(() => {
    const el = sentinel.current
    if (!el || !hasNextPage) return
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting && !isFetchingNextPage) fetchNextPage()
      },
      { rootMargin: '800px 0px' },
    )
    observer.observe(el)
    return () => observer.disconnect()
  }, [hasNextPage, isFetchingNextPage, fetchNextPage])

  if (home.isPending) return <div className="rows-loading"><div className="row-skeleton" /><div className="row-skeleton" /></div>
  if (home.isError) return <p className="notice">홈을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>
  const rows = home.data.pages.flatMap((p) => p.rows)
  if (rows.length === 0) return <p className="notice">아직 작품이 없습니다. 관리 API로 수집 잡을 실행하세요.</p>
  return (
    <div className="rows">
      <Hero />
      <PersonalRows />
      {rows.map((row) => (
        <Row key={row.key} row={row} />
      ))}
      {isFetchingNextPage && <div className="row-skeleton" aria-label="줄을 더 불러오는 중" />}
      {hasNextPage && !isFetchingNextPage && (
        <button className="more" onClick={() => fetchNextPage()}>더 보기</button>
      )}
      <div ref={sentinel} className="rows-sentinel" aria-hidden />
      {!hasNextPage && <p className="muted small rows-end">오늘의 홈은 여기까지예요. 내일은 다른 주제로 바뀝니다.</p>}
    </div>
  )
}
