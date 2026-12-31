import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  // 预先预构建重依赖，避免运行中二次优化导致模块 504（Outdated Optimize Dep）进而使路由懒加载失败
  optimizeDeps: {
    include: ['element-plus', '@element-plus/icons-vue', 'echarts', 'axios', 'pinia', 'vue-router']
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
