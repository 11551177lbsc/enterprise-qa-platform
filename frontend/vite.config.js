import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  base: '/workbench/',
  server: {
    host: '127.0.0.1',
    proxy: {
      '/api/support': 'http://127.0.0.1:8080',
      '/api/agent': 'http://127.0.0.1:8080',
      '/auth': 'http://127.0.0.1:8080',
    },
  },
})
