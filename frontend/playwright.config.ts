import { defineConfig, devices } from '@playwright/test'

/**
 * 화면 e2e 테스트. 백엔드 없이 e2e/fixtures/api.json(가짜 API 응답)으로 돈다 → CI에서도 화면만으로 확인.
 *   npm run test:e2e
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 30_000,
  fullyParallel: true,
  reporter: process.env.CI ? 'github' : 'list',
  use: { baseURL: 'http://localhost:5176', colorScheme: 'dark', locale: 'ko-KR' },
  projects: [
    { name: 'pc', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { ...devices['iPhone 15'], defaultBrowserType: 'chromium' } },
  ],
  // 개발 서버와 겹치지 않게 다른 포트. 프록시 대상 백엔드는 없어도 된다 (API는 테스트가 가로챔)
  webServer: { command: 'npx vite --port 5176 --strictPort --bypass-lock', port: 5176, reuseExistingServer: !process.env.CI },
})
