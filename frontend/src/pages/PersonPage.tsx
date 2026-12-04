import { useQuery } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { api, ApiError, TMDB_IMAGE } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'

/**
 * 사람 화면: 이 사람이 출연 · 참여한 작품 중 국내 OTT에서 볼 수 있는 것(우리 카탈로그)만 인기순 카드로.
 * 카드 제목 아래 한 줄은 배역 또는 맡은 일. TMDB 전체 작품 수도 함께 보여 준다.
 */
export function PersonPage() {
  const id = Number(useParams().id)
  const person = useQuery({ queryKey: ['person', id], queryFn: () => api.person(id), staleTime: 60 * 60_000, enabled: id > 0 })
  const { byId } = useProviders()
  if (person.isPending) return <p className="muted" role="status">불러오는 중…</p>
  if (person.isError) {
    return <p className="notice">{person.error instanceof ApiError && person.error.status === 404 ? '찾을 수 없는 사람이에요.' : '사람 정보를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.'}</p>
  }
  const p = person.data
  return (
    <>
      <header className="person-head">
        {p.profilePath ? <img className="person-photo" src={`${TMDB_IMAGE}/w185${p.profilePath}`} alt="" /> : <span className="person-photo" aria-hidden />}
        <div>
          <h1>{p.name}</h1>
          <p className="muted">
            {[p.knownFor, `OTT에서 볼 수 있는 작품 ${p.titles.length}편`, p.totalWorks > p.titles.length ? `전체 ${p.totalWorks}편` : null]
              .filter(Boolean).join(' · ')}
          </p>
        </div>
      </header>
      {p.titles.length === 0
        ? <p className="empty-hint muted">국내 OTT에서 볼 수 있는 작품이 아직 없어요.</p>
        : (
          <ul className="grid">
            {p.titles.map(({ title, role, cast }) => (
              <TitleCardView key={title.id} title={title} providerById={byId} role={cast ? `${voice(role)} 역` : role} />
            ))}
          </ul>
        )}
    </>
  )
}

/** TMDB 배역의 "(voice)"를 한글로 */
const voice = (role: string) => role.replace(/\s*\(voice\)/gi, ' (목소리)')
