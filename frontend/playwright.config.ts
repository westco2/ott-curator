import { defineConfig, devices } from '@playwright/test'

/**
 * 화면 e2e 테스트. 백엔드 없이 e2e/fixtures/api.json(가짜 API 응답)으로 돈다 → CI에서도 화면만으로 확인.
 *   npm run test:e2e
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 30_000,
  fullyParallel: true,
  // 기본값(CPU 12개의 절반 = 작업자 6)은 이 맥에서 넘친다: 에이전트가 띄운 작업은 배경 우선순위라 효율 코어 4개만 쓴다 (OTT-3).
  // 더 돌리고 싶으면 --workers=N. CI는 Playwright 기본값 그대로
  workers: process.env.CI ? undefined : 3,
  reporter: process.env.CI ? 'github' : 'list',
  // 움직임 줄이기(reducedMotion): 대표 작품 배경 확대 애니메이션(hero-zoom)이 화면 없는 Chromium에서는 그림을 매 프레임 다시 그려
  // PC 홈 한 장이 가만히 있어도 CPU 한 개 가까이를 쓴다. 작업자 여럿이 CPU를 나눠 쓰면 홈이 5초 안에 뜨지 못해 홈 시험이 무작위로
  // 실패했다 (OTT-3). 앱은 이 설정에서 장식 애니메이션 · 자동 넘김을 끈다. hero.spec.ts가 이 설정과 '도는 애니메이션 없음'을 확인한다.
  use: { baseURL: 'http://localhost:5176', colorScheme: 'dark', locale: 'ko-KR', reducedMotion: 'reduce' },
  projects: [
    { name: 'pc', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { ...devices['iPhone 15'], defaultBrowserType: 'chromium' } },
  ],
  // 개발 서버와 겹치지 않게 다른 포트. 프록시 대상 백엔드는 없어도 된다 (API는 테스트가 가로챔)
  // 개발 서버가 아니라 빌드한 결과(vite preview)로 돈다: 개발 서버는 페이지마다 모듈 60여 개를 따로 보내고 React도 개발 모드라
  // 홈 한 번 띄우는 데 CPU가 2~3배 든다 (OTT-3). 빌드는 몇 초
  webServer: {
    command: 'npx vite build --logLevel warn && npx vite preview --port 5176 --strictPort --bypass-lock',
    port: 5176,
    reuseExistingServer: !process.env.CI,
  },
})
