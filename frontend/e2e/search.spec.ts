import { API, expect, normalize, test } from './fixtures'

const [card] = (API[normalize('/api/titles?page=0&size=40&sort=POPULAR')] as { items: object[] }).items
const moneyHeist = { ...card, titleKo: '종이의 집', originalTitle: 'La Casa de Papel', titleEn: 'Money Heist' }

test('두 낱말이어도 검색어로 시작하는 제목이 있으면 제목으로 찾은 작품을 먼저', async ({ page, api }) => {
  await api({ '/api/search': [moneyHeist], '/api/search/semantic': [] })
  await page.goto('/search?q=' + encodeURIComponent('Money heist'))
  await expect(page.getByRole('heading', { level: 2 }).first()).toContainText('제목으로 찾은 작품')
  await page.goto('/search?q=' + encodeURIComponent('종이의 집'))
  await expect(page.getByRole('heading', { level: 2 }).first()).toContainText('제목으로 찾은 작품')
})

test('제목 검색이 늦게 와도 그려진 뒤에 위아래가 뒤바뀌지 않는다', async ({ page, api }) => {
  let answer = () => {}
  const late = new Promise<void>((resolve) => { answer = resolve })
  await api({ '/api/search': async () => { await late; return [moneyHeist] }, '/api/search/semantic': [] })
  await page.goto('/search?q=' + encodeURIComponent('종이의 집'))
  await expect(page.getByLabel('찾는 중')).toBeVisible()
  await expect(page.getByRole('heading', { level: 2 })).toHaveCount(0)
  answer()
  await expect(page.getByRole('heading', { level: 2 }).first()).toContainText('제목으로 찾은 작품')
})

test('제목이 아닌 문장이면 뜻으로 찾은 작품을 먼저', async ({ page, api }) => {
  await api({ '/api/search': [moneyHeist], '/api/search/semantic': [] })
  await page.goto('/search?q=' + encodeURIComponent('무서운 영화'))
  await expect(page.getByText('제목으로 찾은 작품 1')).toBeVisible()
  await expect(page.getByRole('heading', { level: 2 }).first()).toContainText('뜻으로 찾은 작품')
})
