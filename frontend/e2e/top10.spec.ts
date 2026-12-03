import { API, expect, test } from './fixtures'

type Home = { rows: { key: string; items: { id: number }[]; ranks: number[] | null; missing?: unknown }[] }

test('TOP 10에서 보여 줄 수 없는 순위는 이유를 적은 빈 카드로 자리를 지킨다', async ({ page, api }) => {
  const home = structuredClone(API['/api/home?limit=6&offset=0']) as Home
  home.rows[0].missing = [{ rank: 7, showTitle: "The Devil's Plan B", reason: 'TMDB에 아직 한국 넷플릭스 정보가 없어요' }]
  await api({ '/api/home?limit=6&offset=0': home })
  await page.goto('/')

  const row = page.getByRole('region', { name: home.rows[0].key === 'netflix-top10-tv' ? '넷플릭스 시리즈 TOP 10' : /TOP 10/ })
  const cards = row.locator('.row-track > li')
  await expect(cards).toHaveCount(10)
  const missing = cards.nth(6)
  await expect(missing).toHaveClass(/row-missing/)
  await expect(missing).toContainText("The Devil's Plan B")
  await expect(missing).toContainText('TMDB에 아직 한국 넷플릭스 정보가 없어요')
  await expect(missing.locator('a')).toHaveCount(0)                    // 누를 수 없다
  await expect(cards.nth(7).locator('.sr-only')).toHaveText('8위 ')   // 뒤 순위는 그대로
  // 다른 TOP 10 줄은 빈 카드가 없으면 그대로 9장
  await expect(page.getByRole('region', { name: '넷플릭스 영화 TOP 10' }).locator('.row-track > li')).toHaveCount(9)
})
