import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true
      }
    }
  },
  build: {
    // 说明：重型依赖（Milkdown/Crepe、Shiki、KaTeX、AntV G6）已通过
    // defineAsyncComponent + 动态 import() 天然切成独立懒加载块，
    // 首屏只需 index 块（约 75KB）。刻意不做 manualChunks 强行归并：
    // 一旦把这类库提升为共享 vendor 块，Vite 会在 index.html 里对它们
    // 加 modulepreload，反而让首屏并行下载 2.8MB 编辑器 + 1.3MB 高亮库。
    // 这里只调高告警阈值，避免已知的懒加载大块产生噪音告警。
    chunkSizeWarningLimit: 1500
  }
})