import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [vue()],
  base: './',
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': 'http://127.0.0.1:8080',
      '/actuator': 'http://127.0.0.1:8080'
    }
  },
  build: {
    outDir: fileURLToPath(new URL('../aibot-agent-server/src/main/resources/static', import.meta.url)),
    emptyOutDir: true,
    sourcemap: false
  }
})
