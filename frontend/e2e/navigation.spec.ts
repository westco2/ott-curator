import { API, expect, HOME_FIRST_TITLE, normalize, test } from './fixtures'

/** 상단 메뉴(PC) 또는 아래 탭(휴대폰)의 링크 */
const navLink = (page: import('@playwright/test').Page, name: string, isMobile: boolean) =>
  (isMobile ? page.locator('.tabbar') : page.locator('.topbar .nav')).getByRole('link', { name, exact: true })

test.beforeEach(async ({ api }) => api())

test('상세에 갔다가 뒤로 오면 보던 스크롤 · 카드 줄 위치 그대로', async ({ page, isMobile }) => {
  await page.goto('/')
  const firstRow = page.locator('.row').first()
  await expect(firstRow.locator('.row-card').first()).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, 900))
  await page.waitForTimeout(300)
  let moved = '0px'
  // 작품이 12편인 줄 (TOP 10 줄은 한 칸만 넘기면 끝이라 화살표가 사라진다)
  const arrowRow = page.locator('.row').filter({ has: page.locator('.row-arrow.right') }).nth(2)
  if (!isMobile) {
    // PC: 화살표로 한 칸 넘긴다 (휴대폰은 화살표가 없다). 클릭 때 화면이 스크롤되지 않게 요소에서 바로 누른다
    await arrowRow.locator('.row-arrow.right').dispatchEvent('click')
    await page.waitForTimeout(600)
    moved = await arrowRow.locator('.row-track').evaluate((el) => (el as HTMLElement).style.transform)
    expect(moved).not.toContain('(0px')
  }
  const y = await page.evaluate(() => window.scrollY)
  // 화면 가운데쯤 보이는 카드를 누른다 (Playwright 클릭은 필요하면 스크롤하므로 요소에서 바로 클릭)
  await page.evaluate(() => {
    const card = [...document.querySelectorAll<HTMLElement>('.row-card')].find((el) => {
      const b = el.getBoundingClientRect()
      return b.top > 100 && b.bottom < innerHeight - 100 && b.left >= 0 && b.right <= innerWidth
    })
    card!.click()
  })
  await expect(page).toHaveURL(/\/title\//)
  await page.goBack()
  await expect(page).toHaveURL(/\/$/)
  // 1px 안팎은 브라우저가 소수점 위치를 반올림하는 차이 (복원 코드도 2px 미만은 맞은 것으로 본다)
  await expect.poll(async () => Math.abs((await page.evaluate(() => window.scrollY)) - y)).toBeLessThan(2)
  if (!isMobile) {
    await expect(arrowRow.locator('.row-track')).toHaveAttribute('style', new RegExp(moved.replace(/[().]/g, '\\$&')))
  }
})

test('홈을 다시 누르면 맨 위 · 첫 카드부터', async ({ page, isMobile }) => {
  await page.goto('/')
  await expect(page.locator('.row-card').first()).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, 900))
  await navLink(page, '추천받기', isMobile).click()
  await expect(page).toHaveURL(/\/recommend/)
  await navLink(page, '홈', isMobile).click()
  await expect(page).toHaveURL(/\/$/)
  await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(0)
  await expect(page.locator('.row-track').first()).toHaveAttribute('style', /translate3d\(0px/)
})

test('TOP 10 줄은 순위 숫자를 보여 준다', async ({ page }) => {
  await page.goto('/')
  const top10 = page.locator('.row').filter({ hasText: 'TOP 10' }).first()
  await expect(top10.locator('.rank').first()).toHaveText('1')
})

test('휴대폰은 아래 탭, PC는 상단 메뉴', async ({ page, isMobile }) => {
  await page.goto('/')
  await expect(page.locator('.tabbar')).toBeVisible({ visible: isMobile })
  await expect(page.locator('.topbar .nav')).toBeVisible({ visible: !isMobile })
  await expect(page.locator(isMobile ? '.tabbar a' : '.topbar .nav a')).toHaveText(isMobile ? ['홈', '추천받기', '내 목록'] : ['홈', '추천받기'])
})

test('없앤 둘러보기 주소는 홈으로 보낸다', async ({ page }) => {
  await page.goto('/browse?genre=DRAMA')
  await expect(page).toHaveURL(/\/$/)
  await expect(page.locator('.row-card').first()).toBeVisible()
})

test('작품이 1편뿐인 줄도 카드가 지나치게 커지지 않는다', async ({ page, api }) => {
  const home = API[normalize('/api/home?offset=0&limit=6')] as { rows: { key: string; items: unknown[] }[] }
  const rows = structuredClone(home.rows)
  rows[2] = { ...rows[2], key: 'single', items: rows[2].items.slice(0, 1) }
  await api({ '/api/home?limit=6&offset=0': { ...home, rows } })
  await page.goto('/')
  const full = await page.locator('.row').nth(1).locator('.row-track > li').first().boundingBox()
  const single = await page.locator('.row').nth(2).locator('.row-track > li').first().boundingBox()
  expect(single!.width).toBeLessThan(full!.width * 1.41)   // 조금 커질 수는 있어도 화면만큼 커지지 않는다
  expect(single!.width).toBeGreaterThanOrEqual(full!.width - 1)
})

test('제작 · 출연: PC는 저장된 사람 모두, 모바일은 5명 + 전체 보기 버튼', async ({ page, api, isMobile }) => {
  await api()
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  const people = page.locator('.people.preview li')
  await expect(people.first()).toBeAttached()
  const total = await people.count()
  expect(total).toBeGreaterThan(5)
  const more = page.getByRole('button', { name: '전체 출연 · 제작진 보기' })
  if (isMobile) {
    await expect(people.filter({ visible: true })).toHaveCount(5)
    await expect(more).toBeVisible()
  } else {
    await expect(people.filter({ visible: true })).toHaveCount(total)
    await expect(more).toBeHidden()
  }
})
