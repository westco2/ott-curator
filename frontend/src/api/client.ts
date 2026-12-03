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

export type Sort = 'POPULAR' | 'QUALITY' | 'LATEST'

export interface Page<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export type HomePage = { rows: HomeRow[]; hasMore: boolean; day: string }

export interface HomeRow {
  key: string
  title: string
  subtitle: string | null
  kind: 'TOP10' | 'ROW'
  items: TitleCard[]
  /** TOP10 줄의 실제 순위 (items와 같은 순서) */
  ranks: number[] | null
  /** 개인 줄: 카드마다 이유 한 줄 (예: "♥ 기생충 · 블랙코미디") */
  reasons?: (string | null)[] | null
  /** 이유 앞 아이콘: heart = 좋아요한 작품 때문 */
  reasonIcon?: 'heart' | null
}

export interface Rating {
  score: number
  votes: number
}

export interface AspectStat {
  pos: number
  neg: number
  neu: number
}

export interface ReviewSummary {
  reviewCount: number
  positiveCount: number
  negativeCount: number
  mixedCount: number
  positiveRatio: number | null
  aspects: Record<string, AspectStat>
  oneLiner: string | null
  pros: string[]
  cons: string[]
  recommendFor: string | null
  notFor: string | null
  consensus: string | null
  insufficientReviews: boolean | null
  summaryModel: string | null
}

export interface TitleView {
  id: number
  type: TitleType
  tmdbId: number
  imdbId: string | null
  titleKo: string | null
  originalTitle: string | null
  overview: string | null
  releaseDate: string | null
  runtimeMinutes: number | null
  seasonCount: number | null
  episodeCount: number | null
  posterPath: string | null
  backdropPath: string | null
  originCountries: string[]
  tmdb: Rating | null
  imdb: Rating | null
  quality: { combinedPct: number | null; genrePct: number | null; qualityScore: number | null }
  genres: string[]
  tags: { code: string; nameKo: string; category: string }[]
  credits: { name: string; role: 'DIRECTOR' | 'CREATOR' | 'CAST'; character: string | null; profilePath: string | null }[]
  providers: { providerId: number; name: string; logoPath: string | null; monetization: string }[]
  reviews: ReviewSummary | null
  awards: Award[]
  reaction: Reaction | null
  inWatchlist: boolean
  watchedAt: string | null
}

export interface Award {
  /** 주요 시상식 이름. null이면 그 밖의 시상식 */
  ceremony: string | null
  nameKo: string | null
  nameEn: string | null
  result: 'WON' | 'NOMINATED'
  year: number | null
}

export interface Season {
  seasonNumber: number
  name: string | null
  airDate: string | null
  episodeCount: number | null
  tmdbScore: number | null
  imdbScore: number | null
  imdbVotes: number | null
  imdbRatedEpisodes: number | null
}

export const TMDB_IMAGE = 'https://image.tmdb.org/t/p'

export type Featured = { title: TitleCard; backdropPath: string; overview: string; oneLiner: string | null; label: string }

export type Reaction = 'LIKE' | 'DISLIKE'
export type ReactedCard = { title: TitleCard; reaction: Reaction }
export type ChatMessage = { role: 'user' | 'assistant'; content: string }
export type RecommendCriteria = {
  type: 'MOVIE' | 'TV' | 'ANY'
  genres: string[]
  tags: string[]
  countries: string[]
  providers: number[]
  yearFrom: number
  yearTo: number
  similarTo: string[]
  keywords: string[]
  summary: string
}
export type RecommendAnswer = { reply: string; criteria: RecommendCriteria; items: { title: TitleCard; reason: string }[] }

async function send<T>(method: string, path: string, body?: unknown): Promise<T> {
  const res = await fetch(path, {
    method,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    const message = await res.json().then((j) => j?.message).catch(() => null)
    throw new Error(message ?? `${res.status} ${path}`)
  }
  return (res.status === 204 ? undefined : res.json()) as Promise<T>
}

async function get<T>(path: string): Promise<T> {
  const res = await fetch(path)
  if (!res.ok) throw new Error(`${res.status} ${path}`)
  return res.json() as Promise<T>
}

export type PersonalRows = { coldStart: boolean; likeCount: number; minLikes: number; rows: HomeRow[] }
export type LibraryItem = { title: TitleCard; inWatchlist: boolean; watchedAt: string | null; reaction: Reaction | null; at: string }
export type Library = { watchlist: LibraryItem[]; watched: LibraryItem[]; liked: LibraryItem[]; disliked: LibraryItem[] }
export type SemanticHit = { title: TitleCard; similarity: number }

export const api = {
  subscriptions: () => get<number[]>('/api/me/subscriptions'),
  setSubscriptions: (providerIds: number[]) => send<number[]>('PUT', '/api/me/subscriptions', { providerIds }),
  watchlist: (id: number, on: boolean) => send<void>(on ? 'PUT' : 'DELETE', `/api/titles/${id}/watchlist`),
  watched: (id: number, on: boolean) => send<void>(on ? 'PUT' : 'DELETE', `/api/titles/${id}/watched`),
  library: () => get<Library>('/api/me/library'),
  personalRows: () => get<PersonalRows>('/api/me/rows'),
  starter: () => get<TitleCard[]>('/api/me/starter'),
  semantic: (q: string, mine: boolean, limit = 36) =>
    get<SemanticHit[]>(`/api/search/semantic?${new URLSearchParams({ q, mine: String(mine), limit: String(limit) })}`),
  providers: () => get<Provider[]>('/api/providers'),
  home: (offset: number, limit = 6) => get<HomePage>(`/api/home?offset=${offset}&limit=${limit}`),
  search: (q: string, limit = 40) => get<TitleCard[]>(`/api/search?${new URLSearchParams({ q, limit: String(limit) })}`),
  title: (id: number) => get<TitleView>(`/api/titles/${id}`),
  seasons: (id: number) => get<Season[]>(`/api/titles/${id}/seasons`),
  genres: () => get<Genre[]>('/api/genres'),
  featured: () => get<Featured[]>('/api/featured'),
  similar: (id: number) => get<TitleCard[]>(`/api/titles/${id}/similar`),
  reactions: () => get<ReactedCard[]>('/api/reactions'),
  react: (id: number, reaction: Reaction | null) =>
    reaction ? send<void>('PUT', `/api/titles/${id}/reaction`, { reaction }) : send<void>('DELETE', `/api/titles/${id}/reaction`),
  recommend: (messages: ChatMessage[], shownIds: number[]) =>
    send<RecommendAnswer>('POST', '/api/recommend/chat', { messages, shownIds }),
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
