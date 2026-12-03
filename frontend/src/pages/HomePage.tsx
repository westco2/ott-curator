import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { Hero } from '../components/Hero'
import { Row } from '../components/Row'

export function HomePage() {
  const home = useQuery({ queryKey: ['home'], queryFn: api.home, staleTime: 5 * 60_000 })
  if (home.isPending) return <p className="muted">불러오는 중…</p>
  if (home.isError) return <p className="notice">홈을 불러오지 못했습니다. 백엔드(8097)가 켜져 있는지 확인하세요.</p>
  if (home.data.length === 0) return <p className="notice">아직 작품이 없습니다. 관리 API로 수집 잡을 실행하세요.</p>
  return (
    <div className="rows">
      <Hero />
      {home.data.map((row) => (
        <Row key={row.key} row={row} />
      ))}
    </div>
  )
}
