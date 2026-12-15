import { execFileSync } from 'node:child_process'
import { defineConfig, devices } from '@playwright/test'

/**
 * 화면 e2e 테스트. 백엔드 없이 e2e/fixtures/api.json(가짜 API 응답)으로 돈다 → CI에서도 화면만으로 확인.
 *   npm run test:e2e
 * 시험 서버 포트는 E2E_PORT로 정할 수 있고, 없으면 빈 포트를 고른다. 남의 서버를 다시 쓰지 않는다 (OTT-5):
 * 이 맥에서는 여러 작업 폴더가 동시에 e2e를 돌려서, 고정 포트면 다른 폴더의 서버(다른 코드)에 붙거나 도중에 그 서버가 꺼졌다.
 */
const port = e2ePort()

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
  use: { baseURL: `http://localhost:${port}`, colorScheme: 'dark', locale: 'ko-KR', reducedMotion: 'reduce' },
  projects: [
    { name: 'pc', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { ...devices['iPhone 15'], defaultBrowserType: 'chromium' } },
  ],
  // 프록시 대상 백엔드는 없어도 된다 (API는 테스트가 가로챔)
  // 개발 서버가 아니라 빌드한 결과(vite preview)로 돈다: 개발 서버는 페이지마다 모듈 60여 개를 따로 보내고 React도 개발 모드라
  // 홈 한 번 띄우는 데 CPU가 2~3배 든다 (OTT-3). 빌드는 몇 초
  webServer: {
    // --strictPort: 포트가 이미 쓰이고 있으면 다른 포트로 옮기지 않고 실패한다
    command: `npx vite build --logLevel warn && npx vite preview --port ${port} --strictPort --bypass-lock`,
    port,
    reuseExistingServer: false,
  },
})

/**
 * 이 파일은 메인 프로세스와 작업자 프로세스에서 따로 읽힌다. 메인이 처음 고른 포트를 process.env.E2E_PORT에 넣어 두면
 * 작업자는 그 환경을 물려받아 같은 포트를 쓴다 (작업자마다 다른 포트를 고르지 않게).
 * 설정 파일은 동기로 읽히므로 빈 포트는 작은 node 프로세스에서 포트 0으로 열어 OS가 준 번호를 받아 온다.
 */
function e2ePort(): number {
  process.env.E2E_PORT ||= execFileSync(process.execPath, ['-e',
    "const s = require('node:net').createServer().listen(0, () => { process.stdout.write(String(s.address().port)); s.close() })",
  ], { encoding: 'utf8' }).trim()
  const port = Number(process.env.E2E_PORT)
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error(`E2E_PORT가 포트 번호가 아니다: ${process.env.E2E_PORT}`)
  return port
}
