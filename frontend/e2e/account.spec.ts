import { API, expect, LOGGED_IN, normalize, test } from './fixtures'

const titles = (API[normalize('/api/titles?page=0&size=40&sort=POPULAR')] as { items: { id: number }[] }).items
const item = (title: unknown) => ({ title, watchedAt: '2026-12-03T10:00:00Z', reaction: null, at: '2026-12-01T00:00:00Z' })

test('계정 관리는 내 목록과 따로: 메뉴에서 들어가 비밀번호 · 로그아웃', async ({ page, api }) => {
  await api(LOGGED_IN())
  await page.goto('/my')
  await expect(page.getByRole('textbox', { name: '현재 비밀번호' })).toHaveCount(0)   // 내 목록에는 비밀번호 칸이 없다
  await page.getByRole('button', { name: '나 메뉴' }).click()
  await expect(page.getByRole('menuitem', { name: '내 목록' })).toBeVisible()
  await page.getByRole('menuitem', { name: '계정 관리' }).click()
  await expect(page).toHaveURL(/\/account$/)
  await expect(page.getByRole('heading', { level: 1, name: '계정 관리' })).toBeVisible()
  await expect(page.getByText('@owner')).toBeVisible()
  await expect(page.getByRole('textbox', { name: '현재 비밀번호' })).toBeVisible()
  await expect(page.getByRole('button', { name: '로그아웃' })).toBeVisible()
})

test('봤어요 목록에는 본 날짜를 붙이지 않는다', async ({ page, api }) => {
  await api(LOGGED_IN({ liked: [], toWatch: [], watched: titles.slice(0, 2).map(item), disliked: [] }))
  await page.goto('/my')
  await page.getByRole('tab', { name: /봤어요/ }).click()
  await expect(page.locator('.grid > li')).toHaveCount(2)
  await expect(page.locator('.grid')).not.toContainText('2026-12-03')
})

test('추천받기의 좋아요는 최근 8편만, 나머지는 내 목록으로', async ({ page, api }) => {
  const reactions = titles.slice(0, 20).map((title, i) => ({ title, reaction: i < 14 ? 'LIKE' : 'DISLIKE', at: '2026-12-01T00:00:00Z' }))
  await api({ ...LOGGED_IN(), '/api/reactions': reactions })
  await page.goto('/recommend')
  const taste = page.getByRole('complementary', { name: '내 취향' })
  await expect(taste.getByRole('heading', { name: /좋아요\s*14/ })).toBeVisible()
  await expect(taste.locator('.taste-list > li')).toHaveCount(8)
  await expect(taste.getByRole('link', { name: '모두 보기' })).toHaveAttribute('href', '/my')
  await expect(taste.getByText('외 1편')).toBeVisible()   // 관심 없음 6편 중 5편만 제목으로
})
