import { defineConfig } from 'vite'
import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'

// Where the dev server forwards API calls. The defaults are the Compose ports,
// so an unchanged `npm run dev` behaves as before. Against a Kubernetes cluster
// one ingress fronts everything, so both point at the same place:
//
//   CYF_DEV_GATEWAY=http://localhost CYF_DEV_ACCOUNT_MANAGER=http://localhost npm run dev
//
// The dev server has to stay on 5173: Keycloak accepts exactly
// http://localhost:5173/* as the redirect address, and account-manager builds
// that address from ACCOUNT_WEB_ORIGIN. Changing the port means changing both.
const GATEWAY = process.env.CYF_DEV_GATEWAY ?? 'http://127.0.0.1:8083'
const ACCOUNT_MANAGER = process.env.CYF_DEV_ACCOUNT_MANAGER ?? 'http://127.0.0.1:8092'

// The (\?.*)? is load-bearing. Vite tests a proxy pattern against req.url, which
// includes the query string, so a pattern anchored straight after the path never
// matched the OIDC callback - it always arrives as
//   /login/oauth2/code/keycloak?state=...&code=...
// Vite then served index.html instead of forwarding, and login died on a blank
// page with no error. nginx does not share this trap: it matches a location
// against the normalised URI, query string excluded, so nginx.conf.template
// anchors the same list directly.
const ACCOUNT_ROUTES =
  '^/(api/accounts/(me|csrf)|oauth2/authorization/keycloak|login/oauth2/code/keycloak|auth/keycloak/logout)(\\?.*)?$'

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    react(),
    babel({ presets: [reactCompilerPreset()] })
  ],
  server: {
    strictPort: true,
    proxy: {
      "/choose-your-fate/": GATEWAY,
      "/scenes/": GATEWAY,
      [ACCOUNT_ROUTES]: ACCOUNT_MANAGER,
    },
  },
})
