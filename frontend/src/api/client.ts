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
  titleEn: string | null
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

/** TOP 10에 올랐지만 우리 카탈로그에 없는 작품 (넷플릭스 영어 제목) */
export type MissingEntry = { rank: number; showTitle: string; status: string; reason: string }

export type HomePage = { rows: HomeRow[]; hasMore: boolean; day: string }

export interface HomeRow {
  key: string
  title: string
  subtitle: string | null
  kind: 'TOP10' | 'ROW'
  items: TitleCard[]
  /** TOP10 줄의 실제 순위 (items와 같은 순서) */
  ranks: number[] | null
  /** TOP10 줄에서 작품을 보여 줄 수 없는 순위: 그 자리에 이유를 적은 빈 카드를 끼운다 */
  missing?: MissingEntry[] | null
  /** TOP10 줄에서 같은 작품의 여러 시즌이 함께 올랐을 때 카드마다 시즌 (items와 같은 순서) */
  seasons?: (string | null)[] | null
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
  credits: { personId: number; name: string; role: 'DIRECTOR' | 'CREATOR' | 'CAST'; character: string | null; profilePath: string | null }[]
  providers: { providerId: number; name: string; logoPath: string | null; monetization: string }[]
  reviews: ReviewSummary | null
  awards: Award[]
  reaction: Reaction | null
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

/** status로 401(로그인 필요) 등을 구분할 수 있는 오류 */
export class ApiError extends Error {
  readonly status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

/** 쿠키 세션이라 쓰기 요청에는 CSRF 토큰을 헤더로 함께 보낸다 (서버가 XSRF-TOKEN 쿠키로 내려준다) */
function xsrfToken(): string | null {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/)
  return m ? decodeURIComponent(m[1]) : null
}

async function ensureXsrf(): Promise<string | null> {
  // 로그인 · 로그아웃 직후에는 토큰이 바뀌어 쿠키가 비어 있을 수 있다 → 로그인 상태 조회로 새로 받는다
  if (!xsrfToken()) await fetch('/api/auth/me')
  return xsrfToken()
}

async function fail(res: Response, path: string): Promise<never> {
  const message = await res.json().then((j) => j?.message).catch(() => null)
  throw new ApiError(message ?? `${res.status} ${path}`, res.status)
}

async function send<T>(method: string, path: string, body?: unknown, form?: URLSearchParams): Promise<T> {
  const token = await ensureXsrf()
  const headers: Record<string, string> = {}
  if (token) headers['X-XSRF-TOKEN'] = token
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  const res = await fetch(path, {
    method,
    headers,
    body: form ?? (body === undefined ? undefined : JSON.stringify(body)),
  })
  if (!res.ok) return fail(res, path)
  return (res.status === 204 ? undefined : res.json()) as Promise<T>
}

async function get<T>(path: string): Promise<T> {
  const res = await fetch(path)
  if (!res.ok) return fail(res, path)
  return res.json() as Promise<T>
}

export type Me = { id: number; username: string; displayName: string }
export type MeResponse = { user: Me | null; signupOpen: boolean; demoAvailable: boolean }
export type SignupBody = { inviteCode: string; username: string; displayName: string; password: string }

export type PersonalRows = { coldStart: boolean; likeCount: number; minLikes: number; rows: HomeRow[] }
export type LibraryItem = { title: TitleCard; watchedAt: string | null; reaction: Reaction | null; at: string }
/** toWatch: 좋아요했지만 아직 안 본 작품 */
export type Library = { liked: LibraryItem[]; toWatch: LibraryItem[]; watched: LibraryItem[]; disliked: LibraryItem[] }
/** 카드마다 내 표시를 그리기 위한 작품 id 목록 */
export type Marks = { liked: number[]; disliked: number[]; watched: number[] }
export type SemanticHit = { title: TitleCard; similarity: number }
/** 작품 전체 출연 · 제작진 (TMDB에서 바로). role: 제작진은 "감독 · 각본" 같은 맡은 일, 출연진은 배역 */
export type CreditPerson = { id: number; name: string; profilePath: string | null; role: string | null }
export type FullCredits = { crew: CreditPerson[]; cast: CreditPerson[] }
/** 사람 화면: 우리 카탈로그(국내 OTT)에 있는 작품만 카드로, totalWorks는 TMDB 전체 작품 수 */
export type PersonPage = {
  id: number
  name: string
  profilePath: string | null
  knownFor: string | null
  totalWorks: number
  /** role: 출연이면 배역(cast true), 아니면 맡은 일(감독 · 각본 …). 둘 다면 " · "로 이어서 */
  titles: { title: TitleCard; role: string; cast: boolean }[]
}

export const api = {
  me: () => get<MeResponse>('/api/auth/me'),
  login: (username: string, password: string, remember: boolean) => {
    const form = new URLSearchParams({ username, password })
    if (remember) form.set('remember-me', 'on')
    return send<Me>('POST', '/api/auth/login', undefined, form)
  },
  logout: () => send<void>('POST', '/api/auth/logout'),
  demoLogin: () => send<Me>('POST', '/api/auth/demo'),
  signup: (body: SignupBody) => send<Me>('POST', '/api/auth/signup', body),
  changePassword: (current: string, next: string) => send<void>('PUT', '/api/auth/password', { current, next }),
  subscriptions: () => get<number[]>('/api/me/subscriptions'),
  setSubscriptions: (providerIds: number[]) => send<number[]>('PUT', '/api/me/subscriptions', { providerIds }),
  watched: (id: number, on: boolean) => send<void>(on ? 'PUT' : 'DELETE', `/api/titles/${id}/watched`),
  library: () => get<Library>('/api/me/library'),
  marks: () => get<Marks>('/api/me/marks'),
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
  credits: (id: number) => get<FullCredits>(`/api/titles/${id}/credits`),
  person: (id: number) => get<PersonPage>(`/api/people/${id}`),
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
