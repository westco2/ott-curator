import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// 개발 중 /api 요청은 백엔드(8097)로 넘긴다
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5175,
    // Tailscale 이름(mini-macmini, *.ts.net)으로 열어도 막지 않는다. IP(100.x · 192.168.x)는 원래 허용
    allowedHosts: ['mini-macmini', '.ts.net'],
    proxy: { '/api': 'http://localhost:8097' },
  },
})
