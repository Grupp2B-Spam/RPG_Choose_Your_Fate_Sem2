import { defineConfig } from 'vite'
import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'

// Which backend the dev server proxies to.
//
// Compose by default, so running `npm run dev` does what it has always done.
// Set CYF_API=cluster to point at the Kubernetes ingress instead.
//
// The two differ in more than an address. Under compose the gateway answers on
// 8083 and AccountManager on 8092, and the session paths go straight to the
// service. In the cluster there is one front door on 443: ingress-session.yaml
// routes the session paths to the gateway, which is the only thing that can
// turn the session cookie into a bearer token. Its certificate is self-signed,
// which is what `secure: false` is for -- it tells the proxy, not the browser,
// to accept it.
//
// The port matters. ACCOUNT_WEB_ORIGIN in the cluster is http://localhost:5173
// because the browser's origin is this dev server, not the ingress: the SPA
// fetches relative paths, so whatever serves the SPA also has to carry the API.
// strictPort keeps Vite from quietly moving to 5174 and breaking the login
// redirect with "Invalid parameter: redirect_uri".
const useCluster = process.env.CYF_API === 'cluster'

const gateway = useCluster ? 'https://localhost' : 'http://127.0.0.1:8083'
const session = useCluster ? 'https://localhost' : 'http://127.0.0.1:8092'
const selfSigned = useCluster ? { secure: false } : {}

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    react(),
    babel({ presets: [reactCompilerPreset()] })
  ],
  server: {
    strictPort: true,
    proxy: {
      "/choose-your-fate/": { target: gateway, ...selfSigned },
      "/scenes/": { target: gateway, ...selfSigned },
      '^/(api/accounts/(me|csrf)|oauth2/authorization/keycloak|login/oauth2/code/keycloak|auth/keycloak/logout)$':
        { target: session, ...selfSigned },
    },
  },
})
