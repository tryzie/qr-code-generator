import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Served by the Java backend under /portal. In dev, API calls are proxied to the backend.
export default defineConfig({
  base: '/portal/',
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:9010' },
  },
});
