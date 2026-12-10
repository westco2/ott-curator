import { expect, test } from './fixtures'

test.beforeEach(async ({ api }) => api())

const currentName = (page: import('@playwright/test').Page) => page.locator('.hero-slide.on h2').textContent()

test('대표 작품: 손으로 넘기고, 마지막 다음은 처음으로', async ({ page, isMobile }) => {
  await page.goto('/')
  await expect(page.locator('.hero-slide.on')).toBeVisible()
  const count = await page.locator('.hero-slide').count()
  expect(count).toBeGreaterThan(1)
  const first = await currentName(page)

  if (isMobile) {
    // 왼쪽으로 밀면 다음
    const box = (await page.locator('.hero-stage').boundingBox())!
    const y = box.y + 80
    const swipe = async (from: number, to: number) => {
      await page.locator('.hero-stage').dispatchEvent('touchstart', { touches: [{ identifier: 1, clientX: from, clientY: y }] })
      await page.locator('.hero-stage').dispatchEvent('touchmove', { touches: [{ identifier: 1, clientX: (from + to) / 2, clientY: y }] })
      await page.locator('.hero-stage').dispatchEvent('touchmove', { touches: [{ identifier: 1, clientX: to, clientY: y }] })
      await page.locator('.hero-stage').dispatchEvent('touchend', { touches: [] })
    }
    await swipe(300, 100)
    await expect.poll(() => currentName(page)).not.toBe(first)
    await swipe(100, 300)
    await expect.poll(() => currentName(page)).toBe(first)
    // 처음에서 오른쪽으로 밀면 마지막
    await swipe(100, 300)
    await expect(page.locator('.hero-slide').nth(count - 1)).toHaveClass(/\bon\b/)
    // 양옆 카드가 걸쳐 보인다
    await expect(page.locator('.hero-slide.side')).toHaveCount(2)
  } else {
    await page.locator('.hero').hover()
    await page.getByRole('button', { name: '다음 작품' }).click()
    await expect.poll(() => currentName(page)).not.toBe(first)
    await page.getByRole('button', { name: '이전 작품' }).click()
    await expect.poll(() => currentName(page)).toBe(first)
    await page.getByRole('button', { name: '이전 작품' }).click()
    await expect(page.locator('.hero-slide').nth(count - 1)).toHaveClass(/\bon\b/)
  }
})

test('움직임 줄이기 설정이면 홈에 계속 도는 애니메이션이 없다 (e2e는 이 설정으로 돈다)', async ({ page }) => {
  // 배경 확대처럼 계속 도는 애니메이션은 화면 없는 Chromium에서 CPU를 크게 써서, 병렬 e2e의 홈이 5초 안에 뜨지 못했다 (OTT-3)
  await page.goto('/')
  await expect(page.locator('.hero-slide.on')).toBeVisible()
  await expect(page.locator('.row-card').first()).toBeVisible()
  expect(await page.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches), 'playwright.config.ts의 reducedMotion').toBe(true)
  await expect.poll(() => page.evaluate(() => document.getAnimations()
    .filter((a) => a.playState === 'running')
    .map((a) => (a as CSSAnimation).animationName ?? (a as CSSTransition).transitionProperty ?? 'animation'))).toEqual([])
})

test('휴대폰: 배경 이미지를 자르지 않고 16:9로 보여 준다', async ({ page, isMobile }) => {
  test.skip(!isMobile)
  await page.goto('/')
  const bg = page.locator('.hero-slide.on .hero-bg')
  await expect(bg).toBeVisible()
  const b = (await bg.boundingBox())!
  expect(b.width / b.height).toBeCloseTo(16 / 9, 1)
})

test('넘길 카드가 더 있는 줄은 오른쪽 여백에 다음 카드가 흐리게 걸쳐 보인다 (화면 안 카드는 그대로)', async ({ page }) => {
  await page.goto('/')
  const row = page.locator('.row-viewport').first()
  await expect(row.locator('.row-track > li').first()).toBeVisible()
  const vp = (await row.boundingBox())!
  const section = (await page.locator('.row-body').first().boundingBox())!
  const cards = await row.locator('.row-track > li').evaluateAll((els) =>
    els.map((e) => ({ left: e.getBoundingClientRect().left, right: e.getBoundingClientRect().right, outside: e.classList.contains('outside') })))
  // 화면 안(본문 폭) 카드는 잘리지 않고 흐리지 않다
  for (const c of cards.filter((c) => c.left >= section.x - 1 && c.right <= section.x + section.width + 1)) expect(c.outside).toBe(false)
  // 본문 오른쪽 끝 다음 카드가 여백(뷰포트 안)에 걸쳐 보이고 흐리게 표시된다
  const peek = cards.find((c) => c.left > section.x + section.width - 1 && c.left < vp.x + vp.width)
  expect(peek, '오른쪽 여백에 걸친 카드').toBeTruthy()
  expect(peek!.outside).toBe(true)
})
