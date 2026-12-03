import { API, expect, HOME_FIRST_TITLE, LOGGED_IN, normalize, test } from './fixtures'

type Marks = { liked: number[]; disliked: number[]; watched: number[] }

/** 표시 API를 흉내 낸다: PUT/DELETE를 받으면 marks가 바뀌고, 다음 /api/me/marks 응답에 반영된다 */
function markServer(start: Marks = { liked: [], disliked: [], watched: [] }) {
  const marks: Marks = structuredClone(start)
  const calls: string[] = []
  const without = (a: number[], id: number) => a.filter((x) => x !== id)
  return {
    marks,
    calls,
    overrides: {
      ...LOGGED_IN(undefined, marks),
      '/api/me/marks': () => marks,
      '*': async (route: import('@playwright/test').Route) => {
        const req = route.request()
        const m = new URL(req.url()).pathname.match(/^\/api\/titles\/(\d+)\/(reaction|watched)$/)
        if (!m || req.method() === 'GET') return undefined
        const id = Number(m[1])
        calls.push(`${req.method()} ${m[2]}${req.postData() ? ' ' + req.postData() : ''}`)
        if (m[2] === 'watched') marks.watched = req.method() === 'PUT' ? [...without(marks.watched, id), id] : without(marks.watched, id)
        else {
          const r = req.method() === 'PUT' ? (JSON.parse(req.postData()!).reaction as string) : null
          marks.liked = r === 'LIKE' ? [...without(marks.liked, id), id] : without(marks.liked, id)
          marks.disliked = r === 'DISLIKE' ? [...without(marks.disliked, id), id] : without(marks.disliked, id)
        }
        await route.fulfill({ status: 204 })
        return 'handled'
      },
    },
  }
}

test('상세: 좋아요 · 봤어요 · 관심 없음 세 버튼, 좋아요와 관심 없음은 하나만', async ({ page, api }) => {
  const server = markServer()
  await api(server.overrides)
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  const group = page.getByRole('group', { name: '내 표시' })
  await expect(group.getByRole('button')).toHaveText(['좋아요', '봤어요', '관심 없음'])
  await group.getByRole('button', { name: '좋아요' }).click()
  await expect(group.getByRole('button', { name: '좋아요' })).toHaveAttribute('aria-pressed', 'true')
  await group.getByRole('button', { name: '관심 없음' }).click()
  await expect(group.getByRole('button', { name: '관심 없음' })).toHaveAttribute('aria-pressed', 'true')
  await expect(group.getByRole('button', { name: '좋아요' })).toHaveAttribute('aria-pressed', 'false')
  await group.getByRole('button', { name: '봤어요' }).click()
  await expect(group.getByRole('button', { name: '봤어요' })).toHaveAttribute('aria-pressed', 'true')
  // 화면은 누르자마자 바뀌고(낙관적 갱신) 저장 요청은 조금 뒤에 끝난다 → 서버 쪽은 기다렸다가 확인
  await expect.poll(() => server.marks).toEqual({ liked: [], disliked: [HOME_FIRST_TITLE], watched: [HOME_FIRST_TITLE] })
})

test('홈 카드: 마우스를 올리면 표시 버튼, 누르면 저장되고 상세로 넘어가지 않는다', async ({ page, api, isMobile }) => {
  test.skip(isMobile, '터치 기기에서는 카드 위 버튼을 그리지 않는다')
  const server = markServer()
  await api(server.overrides)
  await page.goto('/')
  const card = page.locator('.row').first().locator('.row-track > li').first()
  await expect(card.locator('.row-poster > img')).toBeAttached()
  await expect(card.locator('.card-marks')).toBeAttached()
  await expect(card.locator('.card-mark').first()).toHaveCSS('opacity', '0')   // 마우스가 없으면 숨김
  await card.hover()
  await expect(card.locator('.card-mark').first()).toHaveCSS('opacity', '1')
  await card.getByRole('button', { name: '좋아요' }).click()
  await expect(page).toHaveURL(/\/$/)
  await expect(card.getByRole('button', { name: '좋아요' })).toHaveAttribute('aria-pressed', 'true')
  await expect.poll(() => server.calls).toEqual(['PUT reaction {"reaction":"LIKE"}'])

  await page.mouse.move(0, 0)
  await expect(card.getByRole('button', { name: '좋아요' })).toHaveCSS('opacity', '0')   // 누른 표시도 마우스를 올렸을 때만 보인다
  await card.hover()
  await expect(card.getByRole('button', { name: '좋아요' })).toHaveCSS('opacity', '1')
})

test('관심 없음 표시한 작품은 목록에서 빠지지 않고 흐리게', async ({ page, api }) => {
  const home = API[normalize('/api/home?offset=0&limit=6')] as { rows: { items: { id: number }[] }[] }
  const target = home.rows[1].items[0].id
  await api(markServer({ liked: [], disliked: [target], watched: [] }).overrides)
  await page.goto('/')
  const card = page.locator('.row').nth(1).locator('.row-track > li').first()
  await expect(card).toHaveClass(/is-disliked/)
  await expect(page.locator('.row').nth(1).locator('.row-track > li').nth(1)).not.toHaveClass(/is-disliked/)
})

test('표시를 바꾸면 아래에 짧은 알림, 되돌리기를 누르면 원래대로', async ({ page, api }) => {
  const server = markServer({ liked: [HOME_FIRST_TITLE], disliked: [], watched: [] })
  await api(server.overrides)
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  const group = page.getByRole('group', { name: '내 표시' })
  const toast = page.getByRole('status').locator('.toast')
  await expect(group.getByRole('button', { name: '좋아요' })).toHaveAttribute('aria-pressed', 'true')

  await group.getByRole('button', { name: '관심 없음' }).click()
  await expect(toast).toContainText('관심 없음 · 추천에서 빼 드릴게요')
  await expect.poll(() => server.marks.disliked).toEqual([HOME_FIRST_TITLE])

  await group.getByRole('button', { name: '봤어요' }).click()
  await expect(toast).toHaveCount(1)                                    // 쌓이지 않고 바뀐다
  await expect(toast).toContainText('봤어요로 표시했어요')

  await toast.getByRole('button', { name: '되돌리기' }).click()
  await expect(toast).toHaveCount(0)
  await expect(group.getByRole('button', { name: '봤어요' })).toHaveAttribute('aria-pressed', 'false')
  // 관심 없음은 그대로 (되돌리기는 마지막 것만)
  await expect.poll(() => server.marks).toEqual({ liked: [], disliked: [HOME_FIRST_TITLE], watched: [] })
})

test('저장에 실패하면 알림으로 알려 주고 화면은 되돌린다', async ({ page, api }) => {
  const server = markServer()
  await api({ ...server.overrides, '*': async (route: import('@playwright/test').Route) => {
    if (/\/reaction$/.test(new URL(route.request().url()).pathname) && route.request().method() !== 'GET') {
      await route.fulfill({ status: 500, json: {} })
      return 'handled'
    }
    return undefined
  } })
  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  const group = page.getByRole('group', { name: '내 표시' })
  await group.getByRole('button', { name: '좋아요' }).click()
  await expect(page.getByRole('status').locator('.toast.error')).toContainText('저장하지 못했어요')
  await expect(group.getByRole('button', { name: '좋아요' })).toHaveAttribute('aria-pressed', 'false')
})
