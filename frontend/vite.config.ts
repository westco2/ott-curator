import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// 개발 중 /api 요청은 백엔드(8097)로 넘긴다
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5175,
    proxy: { '/api': 'http://localhost:8097' },
  },
})
