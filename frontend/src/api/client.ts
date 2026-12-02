export type TitleType = 'MOVIE' | 'TV'

export interface Provider {
  id: number
  name: string
  logoPath: string | null
}

export interface TitleCard {
  id: number
  type: TitleType
  tmdbId: number
  titleKo: string | null
  originalTitle: string | null
  releaseDate: string | null
  posterPath: string | null
  tmdbScore: number | null
  tmdbVotes: number | null
  imdbScore: number | null
  imdbVotes: number | null
  /** 정규화 품질 백분위 (0~1, 영화/드라마 안에서) */
  qualityPct: number | null
  genres: string[]
  providerIds: number[]
}

export interface Genre {
  code: string
  nameKo: string
  count: number
}

export type Sort = 'POPULAR' | 'QUALITY'

export interface Page<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export const TMDB_IMAGE = 'https://image.tmdb.org/t/p'

async function get<T>(path: string): Promise<T> {
  const res = await fetch(path)
  if (!res.ok) throw new Error(`${res.status} ${path}`)
  return res.json() as Promise<T>
}

export const api = {
  providers: () => get<Provider[]>('/api/providers'),
  genres: () => get<Genre[]>('/api/genres'),
  titles: (params: {
    type?: TitleType
    provider?: number
    genre?: string
    sort?: Sort
    page: number
    size?: number
  }) => {
    const q = new URLSearchParams({ page: String(params.page), size: String(params.size ?? 40) })
    if (params.genre) q.set('genre', params.genre)
    if (params.sort) q.set('sort', params.sort)
    if (params.type) q.set('type', params.type)
    if (params.provider) q.set('provider', String(params.provider))
    return get<Page<TitleCard>>(`/api/titles?${q}`)
  },
}
