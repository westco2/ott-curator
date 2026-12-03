import { expect, test } from './fixtures'

test.beforeEach(async ({ api }) => api())

test('장르를 고르면 주소 · 결과 줄이 바뀌고, 스크롤은 그대로', async ({ page }) => {
  await page.goto('/browse')
  await expect(page.locator('.grid > li').first()).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, 150))
  await page.locator('.genre-row').getByRole('button', { name: '드라마', exact: true }).click()
  await expect(page).toHaveURL(/genre=DRAMA/)
  await expect(page.locator('.result-line')).toContainText('드라마')
  await expect(page.getByRole('button', { name: '필터 초기화' })).toBeVisible()
  expect(await page.evaluate(() => window.scrollY)).toBe(150)

  await page.getByRole('button', { name: '필터 초기화' }).click()
  await expect(page).not.toHaveURL(/genre=/)
})

test('OTT를 고르면 그 로고만 선택 표시', async ({ page }) => {
  await page.goto('/browse')
  await page.locator('.ott-row').getByRole('button', { name: 'Netflix' }).click()
  await expect(page).toHaveURL(/provider=8/)
  await expect(page.locator('.ott-pick.active')).toHaveCount(1)
  await expect(page.locator('.ott-pick.dim').first()).toBeVisible()
})

test('카드는 모두 같은 줄 구성 (순위 칸이 빠진 카드가 없다)', async ({ page }) => {
  await page.goto('/browse')
  const cards = page.locator('.grid > li')
  await expect(cards.first()).toBeVisible()
  const n = await cards.count()
  await expect(page.locator('.grid > li .rank-pill')).toHaveCount(n)
})

test('투표가 10개 미만인 평점은 숨긴다', async ({ page, api }) => {
  const base = { type: 'MOVIE', tmdbId: 1, originalTitle: null, releaseDate: '2026-01-01', posterPath: null, genres: [], providerIds: [], qualityPct: null }
  await api({
    '/api/titles?page=0&size=40&sort=POPULAR': {
      page: 0, size: 40, total: 2,
      items: [
        { ...base, id: 1, titleKo: '투표 적음', tmdbScore: 10, tmdbVotes: 2, imdbScore: null, imdbVotes: null },
        { ...base, id: 2, titleKo: '투표 충분', tmdbScore: 7.5, tmdbVotes: 300, imdbScore: 7.1, imdbVotes: 5 },
      ],
    },
  })
  await page.goto('/browse')
  const few = page.locator('.grid > li').filter({ hasText: '투표 적음' })
  await expect(few.locator('.card-scores')).toHaveText('평가가 아직 적어요')
  const enough = page.locator('.grid > li').filter({ hasText: '투표 충분' })
  await expect(enough.locator('.card-scores')).toHaveText('TMDB 7.5')   // IMDb는 5표라 숨김
})
