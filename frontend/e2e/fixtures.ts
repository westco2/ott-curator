import { test as base, type Page, type Route } from '@playwright/test'
import { readFileSync } from 'node:fs'

export const API: Record<string, unknown> = JSON.parse(readFileSync(new URL('./fixtures/api.json', import.meta.url), 'utf8'))

export const normalize = (pathAndQuery: string) => {
  const url = new URL(pathAndQuery, 'http://x')
  url.searchParams.sort()
  return url.pathname + (url.search || '')
}

const homeItems = (API[normalize('/api/home?offset=0&limit=6')] as { rows: { items: { id: number }[] }[] }).rows.flatMap((row) => row.items)
export const HOME_FIRST_TITLE = homeItems[0].id
/** 홈 줄에 나온 작품 카드 (겹치는 작품은 한 번만). 검색 결과 · 내 목록의 가짜 응답을 만들 때 쓴다 */
export const CARDS = [...new Map(homeItems.map((card) => [card.id, card])).values()]

export type ApiOverrides = Record<string, unknown | ((route: Route) => unknown)>
export const ME = { id: 1, username: 'owner', displayName: '나' }

/** 로그인 안 한 상태의 기본 응답 */
const ANON: ApiOverrides = {
  '/api/auth/me': { user: null, signupOpen: true },
  '/api/me/rows': 401,
  '/api/me/library': 401,
  '/api/me/marks': 401,
}

/** 로그인한 상태로 바꿀 때 쓰는 응답 묶음 */
export const LOGGED_IN = (
  library = { liked: [], toWatch: [], watched: [], disliked: [] },
  marks: { liked: number[]; disliked: number[]; watched: number[] } = { liked: [], disliked: [], watched: [] },
): ApiOverrides => ({
  '/api/auth/me': { user: ME, signupOpen: false },
  '/api/me/library': library,
  '/api/me/marks': marks,
  '/api/me/subscriptions': [],
  '/api/me/rows': { coldStart: true, likeCount: 0, minLikes: 3, rows: [] },
  '/api/me/starter': [],
})

/**
 * 모든 /api 요청을 가짜 응답으로 바꾸고, TMDB 포스터 같은 바깥 이미지는 빈 응답으로 막는다 (네트워크 없이 돈다).
 * 테스트마다 api(...)로 응답을 덮어쓸 수 있다. 숫자는 그 상태 코드로 응답. 함수는 요청을 받아 응답을 돌려준다.
 */
export async function mockApi(page: Page, overrides: ApiOverrides = {}) {
  const table: ApiOverrides = { ...ANON, ...overrides }
  await page.route(/image\.tmdb\.org|^https?:\/\/(?!localhost)/, (route) => route.fulfill({ status: 204, body: '' }))
  // '**/api/**'로 걸면 화면 소스(/src/api/client.ts)까지 가로채므로 경로가 /api/로 시작하는 요청만
  await page.route((url) => url.pathname.startsWith('/api/'), async (route) => {
    // '*': 모든 요청을 먼저 볼 수 있는 처리기 ('handled'를 돌려주면 거기서 끝, undefined면 아래 표로)
    const first = table['*']
    if (typeof first === 'function' && (await (first as (r: Route) => unknown)(route)) === 'handled') return
    const url = new URL(route.request().url())
    const key = normalize(url.pathname + url.search)
    // 상세는 어떤 작품을 눌러도 저장해 둔 한 작품의 응답으로 대신한다
    const detail = url.pathname.replace(/^\/api\/titles\/\d+/, `/api/titles/${HOME_FIRST_TITLE}`)
    const hit = key in table ? table[key] : url.pathname in table ? table[url.pathname] : API[key] ?? API[detail]
    const value = typeof hit === 'function' ? await (hit as (r: Route) => unknown)(route) : hit
    if (value === undefined) return route.fulfill({ status: 404, json: { message: `가짜 응답 없음: ${key}` } })
    if (value === 'handled') return
    if (typeof value === 'number') return route.fulfill({ status: value, json: { message: 'status' } })
    return route.fulfill({ json: value })
  })
}

export const test = base.extend<{ api: (overrides?: ApiOverrides) => Promise<void> }>({
  // Playwright 픽스처의 두 번째 인자 (React 훅 use와 이름이 같아 린트가 오해하지 않게 다른 이름)
  api: async ({ page }, provide) => {
    await provide((overrides) => mockApi(page, overrides))
  },
})
export { expect } from '@playwright/test'
