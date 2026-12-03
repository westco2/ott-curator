import { expect, HOME_FIRST_TITLE, LOGGED_IN, ME, test } from './fixtures'

test('로그인 안 하고 좋아요를 누르면 로그인 화면으로, 로그인하면 원래 화면으로', async ({ page, api }) => {
  let loggedIn = false
  let sentToken: string | undefined
  await api({
    '/api/auth/me': () => (loggedIn ? { user: ME, signupOpen: false } : { user: null, signupOpen: true }),
    '/api/auth/login': async (route) => {
      sentToken = route.request().headers()['x-xsrf-token']
      const body = new URLSearchParams(route.request().postData() ?? '')
      if (body.get('password') !== 'right-pass') {
        await route.fulfill({ status: 401, json: { message: '아이디 또는 비밀번호가 맞지 않아요' } })
        return 'handled'
      }
      loggedIn = true
      return ME
    },
  })
  await page.context().addCookies([{ name: 'XSRF-TOKEN', value: 'tok123', url: 'http://localhost:5176' }])

  await page.goto(`/title/${HOME_FIRST_TITLE}`)
  await page.getByRole('button', { name: '좋아요' }).first().click()
  await expect(page).toHaveURL(new RegExp(`/login\\?next=%2Ftitle%2F${HOME_FIRST_TITLE}`))

  await page.getByLabel('아이디').fill('owner')
  await page.getByLabel('비밀번호').fill('wrong')
  await page.getByRole('button', { name: '로그인' }).last().click()
  await expect(page.getByRole('alert')).toHaveText('아이디 또는 비밀번호가 맞지 않아요')

  await page.getByLabel('비밀번호').fill('right-pass')
  await page.getByRole('button', { name: '로그인' }).last().click()
  await expect(page).toHaveURL(new RegExp(`/title/${HOME_FIRST_TITLE}$`))
  expect(sentToken).toBe('tok123')   // 쓰기 요청에는 CSRF 토큰을 헤더로 보낸다
})

test('로그인 안 하면 내 목록 · 추천받기는 로그인 안내', async ({ page, api }) => {
  await api()
  await page.goto('/my')
  await expect(page.getByRole('heading', { name: '로그인이 필요해요' })).toBeVisible()
  await page.goto('/recommend')
  await expect(page.getByRole('heading', { name: '로그인이 필요해요' })).toBeVisible()
})

test('내 목록: 탭마다 개수, 빈 탭은 안내 문구', async ({ page, api }) => {
  await api(LOGGED_IN())
  await page.goto('/my')
  await expect(page.getByRole('heading', { name: '나님의 목록' })).toBeVisible()
  await expect(page.getByRole('tab')).toHaveText([/좋아요\s*0/, /봤어요\s*0/, /관심 없음\s*0/])
  await expect(page.locator('.empty-hint')).toContainText('보고 싶어요')   // 좋아요 + 안 봄 = 홈 "보고 싶어요" 줄
  await page.getByRole('tab', { name: /관심 없음/ }).click()
  await expect(page.locator('.empty-hint')).toContainText('흐리게')
})

test('체험 계정: 버튼 하나로 들어가고, 비밀번호 바꾸기는 안 보인다', async ({ page, api }) => {
  const DEMO = { id: 2, username: 'demo', displayName: '체험' }
  let inDemo = false
  await api({
    ...LOGGED_IN(),
    '/api/auth/me': () => ({ user: inDemo ? DEMO : null, signupOpen: false, demoAvailable: true }),
    '/api/auth/demo': () => {
      inDemo = true
      return DEMO
    },
  })
  await page.goto('/login?next=%2Fmy')
  await page.getByRole('button', { name: '체험 계정으로 둘러보기' }).click()
  await expect(page).toHaveURL(/\/my$/)
  await expect(page.getByRole('heading', { name: '체험님의 목록' })).toBeVisible()
  await expect(page.getByText('체험 계정이에요')).toBeVisible()
  await expect(page.getByRole('button', { name: '비밀번호 바꾸기' })).toHaveCount(0)
})

test('체험 계정이 꺼져 있으면 버튼이 없다', async ({ page, api }) => {
  await api()
  await page.goto('/login')
  await expect(page.getByRole('button', { name: '로그인' }).last()).toBeVisible()
  await expect(page.getByRole('button', { name: '체험 계정으로 둘러보기' })).toHaveCount(0)
})
