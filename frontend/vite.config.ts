import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '/api/v1/': process.env.HOMECLOUD_API_TARGET?.trim() || 'http://127.0.0.1:8080',
    },
  },
})
