import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// The SPA calls /api/* on its own origin; in dev Vite proxies to the backend, in production the
// ALB routes /api to the API service. No CORS is needed either way.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true, // must match the Keycloak redirect URI
    proxy: { '/api': 'http://localhost:8080' },
  },
})
