import { expect, LOGGED_IN, test } from './fixtures'

test('추천받기: 너무 잦은 요청은 서버 안내를 그대로 보여 주고, 400자부터 글자 수', async ({ page, api }) => {
  await api({ ...LOGGED_IN(), '/api/recommend/chat': async (route) => {
    await route.fulfill({ status: 429, json: { message: '요청이 너무 잦아요. 30초 뒤에 다시 보내 주세요.' } })
    return 'handled'
  } })
  await page.goto('/recommend')
  const input = page.getByRole('textbox', { name: '추천 요청' })
  await input.fill('잔잔한 영화')
  await expect(page.locator('.chat-count')).toHaveCount(0)
  await page.getByRole('button', { name: '보내기' }).click()
  await expect(page.locator('.bubble.error-text')).toContainText('요청이 너무 잦아요. 30초 뒤에 다시 보내 주세요.')

  await input.fill('가'.repeat(600))                                  // 붙여 넣어도 500자에서 끊긴다
  await expect(input).toHaveValue('가'.repeat(500))
  await expect(page.locator('.chat-count.full')).toHaveText('500/500')
})

test('추천받기: 관계없는 말에는 정해진 안내만 (찾은 조건 · 작품 없음)', async ({ page, api }) => {
  await api({ ...LOGGED_IN(), '/api/recommend/chat': {
    reply: '저는 볼 작품을 찾는 것만 도와드릴 수 있어요.',
    criteria: { intent: 'OTHER', type: 'ANY', genres: [], tags: [], countries: [], providers: [], yearFrom: 0, yearTo: 0, similarTo: [], keywords: [], summary: '' },
    items: [],
  } })
  await page.goto('/recommend')
  await page.getByRole('textbox', { name: '추천 요청' }).fill('오늘 날씨 어때?')
  await page.getByRole('button', { name: '보내기' }).click()
  await expect(page.locator('.bubble.assistant').last()).toHaveText('저는 볼 작품을 찾는 것만 도와드릴 수 있어요.')
  await expect(page.locator('.criteria')).toHaveCount(0)
  await expect(page.locator('.picks')).toHaveCount(0)
})
