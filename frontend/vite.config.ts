import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  cacheDir: process.env.HOMECLOUD_E2E === 'true' ? 'node_modules/.vite-e2e' : 'node_modules/.vite',
  test: { include: ['src/**/*.test.{ts,tsx}'] },
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '/api/v1/': process.env.HOMECLOUD_API_TARGET?.trim() || 'http://127.0.0.1:8080',
    },
  },
})
