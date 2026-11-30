# AccountManager

Keycloak handles sign-in and issues OpenID Connect tokens for the first OAuth integration. AccountManager is a Spring Security resource server. It fetches Keycloak's JSON Web Key Set (JWKS), caches the verification keys, and checks RS256 signatures, issuer, audience, and token timestamps locally. The earlier SOAP public-key endpoint has been retired in favor of the provider's JWKS.

## Run locally

With Java 21, Maven, and Docker running, use these commands from the repository root:

```powershell
mvn -f microservices/accountManager/pom.xml clean verify
docker compose up --build -d keycloak account-manager
```

Keycloak starts in development mode at `http://localhost:8082`. For a new Keycloak data volume, set `KC_BOOTSTRAP_ADMIN_USERNAME` and `KC_BOOTSTRAP_ADMIN_PASSWORD` in your shell before starting Compose to create the initial admin. Use credentials unique to your local environment. The root Compose file imports the `choose-your-fate` realm on first start and persists it in `keycloak-data`. Keycloak skips the import when the realm already exists. For an existing realm, add `http://localhost:5173/` under **Clients → choose-your-fate-web → Valid post logout redirect URIs** so the sign-out button can return to the app.

In the Keycloak admin console, create a test user in the `choose-your-fate` realm and set its password. Start the frontend from its directory with `npm ci` and `npm run dev`, or start the Compose frontend from the repository root with `docker compose up --build -d frontend`. Open `http://localhost:5173` and choose **Sign in with Keycloak**. After sign-in, `/auth/callback` exchanges the authorization code using PKCE and displays the identity returned by AccountManager. Use `localhost` in the browser so the origin matches the registered client.

The frontend keeps Keycloak tokens in memory. Vite and the Docker frontend proxy `/api/accounts/me` to AccountManager on the browser's own origin. The existing game login still handles character and gameplay routes.

| Setting | Local value |
| --- | --- |
| Issuer | `http://localhost:8082/realms/choose-your-fate` |
| Public client ID | `choose-your-fate-web` |
| AccountManager audience | `account-manager` |
| Discovery | `http://localhost:8082/realms/choose-your-fate/.well-known/openid-configuration` |

The realm mapper adds the AccountManager audience to access tokens. Requests use a bearer **access token**:

```powershell
curl.exe --fail --header "Authorization: Bearer $accessToken" http://localhost:8092/api/accounts/me
```

A valid token returns the issuer, subject, and preferred username from its claims. Missing or rejected tokens return HTTP 401. This endpoint is the starting point for a profile API. When adding persistence, use the issuer and subject together to link a profile to the identity provider.

## Configuration

Set `OIDC_ISSUER_URI`, `OIDC_JWKS_URI`, and `OIDC_AUDIENCE` to use another provider or environment. Compose uses Keycloak's browser-visible issuer and fetches keys over the internal network at `http://keycloak:8080`. If you run AccountManager directly with `mvn spring-boot:run`, it uses the issuer URL to build the default JWKS URL. If you run only the AccountManager Compose file, supply a JWKS URL reachable from its container.

The included Keycloak configuration is for local development. A deployed provider needs its own HTTPS issuer, exact redirect URIs, and durable managed storage.

## Remaining integration

- Route the new AccountManager endpoint through the gateway when it is available, and switch game login after the gameplay services accept Keycloak tokens.
- Add AccountManager's profile database and map existing account IDs to Keycloak identities before migrating ownership checks.
- Move RecapManager and other services to provider JWKS after deciding their audience and role mapping. RecapManager currently uses the PEM-based configuration and role claims from its existing setup.
