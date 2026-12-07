import { defineConfig } from 'vite'
import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    react(),
    babel({ presets: [reactCompilerPreset()] })
  ],
  server: {
    strictPort: true,
    proxy: {
      "/choose-your-fate/": "http://127.0.0.1:8083",
      "/scenes/": "http://127.0.0.1:8083",
      '^/(api/accounts/(me|csrf)|oauth2/authorization/keycloak|login/oauth2/code/keycloak|auth/keycloak/logout)$':
        'http://127.0.0.1:8092',
    },
  },
})
