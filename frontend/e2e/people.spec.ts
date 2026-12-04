import { API, expect, HOME_FIRST_TITLE, normalize, test } from './fixtures'

const detail = API[normalize(`/api/titles/${HOME_FIRST_TITLE}`)] as { credits: { personId: number; name: string }[] }
const cast = Array.from({ length: 40 }, (_, i) => ({ id: 5000 + i, name: `배우 ${i + 1}`, profilePath: null, role: `배역 ${i + 1}` }))
const CREDITS = { crew: [{ id: 1, name: '감독 한 명', profilePath: null, role: '감독 · 각본' }], cast }
/** 전체 보기 버튼: PC는 제목 옆 링크, 휴대폰은 사람이 많으면 목록 아래 버튼 하나만 보인다 */
const seeAll = (page: import('@playwright/test').Page) =>
  page.getByRole('button', { name: /^전체 (출연 · 제작진 )?보기$/ }).filter({ visible: true })

test('전체 보기: TMDB 전체 출연진을 모달로, 닫으면 사라진다', async ({ page, api }) => {
  await api({ [`/api/titles/${HOME_FIRST_TITLE}/credits`]: CREDITS })
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  await expect(seeAll(page)).toHaveCount(1)
  await seeAll(page).click()
  const dialog = page.getByRole('dialog', { name: '제작 · 출연' })
  await expect(dialog).toBeVisible()
  await expect(dialog.getByRole('heading', { name: /출연\s*40/ })).toBeVisible()
  await expect(dialog.getByRole('link', { name: /배우 40/ })).toBeAttached()
  await expect(dialog.getByRole('link', { name: /감독 한 명/ })).toContainText('감독 · 각본')
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
})

test('전체 보기: TMDB에서 못 받으면 저장된 사람이라도 보여 준다', async ({ page, api }) => {
  await api({ [`/api/titles/${HOME_FIRST_TITLE}/credits`]: 502 })
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  await expect(seeAll(page)).toHaveCount(1)
  await seeAll(page).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByText('일부만 보여요')).toBeVisible()
  await expect(dialog.getByRole('link')).toHaveCount(detail.credits.length)
})

test('사람을 누르면 그 사람의 OTT 작품 화면, 배역이 제목 아래에', async ({ page, api }) => {
  const first = detail.credits[0]
  const home = API[normalize('/api/home?offset=0&limit=6')] as { rows: { items: unknown[] }[] }
  await api({
    [`/api/people/${first.personId}`]: {
      id: first.personId, name: first.name, profilePath: null, knownFor: '감독', totalWorks: 30,
      titles: home.rows[1].items.slice(0, 3).map((title, i) => ({ title, role: i === 0 ? '감독' : `배역 ${i} (voice)`, cast: i > 0 })),
    },
  })
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  await page.locator('.people.preview').getByRole('link').first().click()
  await expect(page).toHaveURL(new RegExp(`/person/${first.personId}$`))
  await expect(page.getByRole('heading', { level: 1, name: first.name })).toBeVisible()
  await expect(page.getByText('감독 · OTT에서 볼 수 있는 작품 3편 · 전체 30편')).toBeVisible()
  await expect(page.locator('.grid > li')).toHaveCount(3)
  await expect(page.locator('.grid > li').first().locator('.card-role')).toHaveText('감독')
  await expect(page.locator('.grid > li').nth(1).locator('.card-role')).toHaveText('배역 1 (목소리) 역')
})

test('없는 사람은 안내', async ({ page, api }) => {
  await api({ '/api/people/1': 404 })
  await page.goto('/person/1')
  await expect(page.getByText('찾을 수 없는 사람이에요.')).toBeVisible()
})
