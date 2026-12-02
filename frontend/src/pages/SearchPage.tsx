import { useQuery } from '@tanstack/react-query'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import { TitleCardView } from '../components/TitleCardView'
import { useProviders } from '../components/useProviders'

export function SearchPage() {
  const [params] = useSearchParams()
  const q = params.get('q')?.trim() ?? ''
  const { byId } = useProviders()
  const results = useQuery({ queryKey: ['search', q], queryFn: () => api.search(q, 60), enabled: q.length > 0 })

  return (
    <>
      <div className="page-head">
        <h1>“{q}” 검색 결과</h1>
        <p className="muted">{results.isSuccess ? `${results.data.length}편${results.data.length === 60 ? ' 이상' : ''}` : ''}</p>
      </div>
      {results.isError && <p className="notice">검색하지 못했습니다.</p>}
      {results.isSuccess && results.data.length === 0 && (
        <p className="notice">찾는 작품이 없습니다. 띄어쓰기 없이, 원제(영문)나 초성(예: ㄱㅅㅊ)으로도 검색해 보세요.</p>
      )}
      <ul className="grid">
        {results.data?.map((t) => (
          <TitleCardView key={t.id} title={t} providerById={byId} />
        ))}
      </ul>
    </>
  )
}
