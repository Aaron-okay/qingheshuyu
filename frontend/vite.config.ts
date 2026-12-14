import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig(({ mode }) => ({
  plugins: [vue()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': {
        target: loadEnv(mode, '.', '').API_PROXY || 'http://127.0.0.1:8080',
        changeOrigin: false,
      },
    },
  },
  build: { chunkSizeWarningLimit: 1200 },
}));
