import { CARDS, expect, test } from './fixtures'

test('카드는 모두 같은 줄 구성 (순위 칸이 빠진 카드가 없다)', async ({ page, api }) => {
  await api({ '/api/search': CARDS, '/api/search/semantic': [] })
  await page.goto('/search?q=' + encodeURIComponent('작품'))
  await expect(page.locator('.grid > li')).toHaveCount(CARDS.length)
  await expect(page.locator('.grid > li .rank-pill')).toHaveCount(CARDS.length)
})

test('투표가 10개 미만인 평점은 숨긴다', async ({ page, api }) => {
  const base = { type: 'MOVIE', tmdbId: 1, originalTitle: null, titleEn: null, releaseDate: '2026-01-01', posterPath: null, genres: [], providerIds: [], qualityPct: null }
  await api({
    '/api/search': [
      { ...base, id: 1, titleKo: '투표 적음', tmdbScore: 10, tmdbVotes: 2, imdbScore: null, imdbVotes: null },
      { ...base, id: 2, titleKo: '투표 충분', tmdbScore: 7.5, tmdbVotes: 300, imdbScore: 7.1, imdbVotes: 5 },
    ],
    '/api/search/semantic': [],
  })
  await page.goto('/search?q=' + encodeURIComponent('투표'))
  const few = page.locator('.grid > li').filter({ hasText: '투표 적음' })
  await expect(few.locator('.card-scores')).toHaveText('평가가 아직 적어요')
  const enough = page.locator('.grid > li').filter({ hasText: '투표 충분' })
  await expect(enough.locator('.card-scores')).toHaveText('TMDB 7.5')   // IMDb는 5표라 숨김
})
