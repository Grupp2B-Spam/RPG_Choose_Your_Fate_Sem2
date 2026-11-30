# AccountManager

AccountManager signs players in with Keycloak and stores their game profiles in the MySQL Account vault. AccountManager exchanges the authorization code and keeps the tokens in its server-side session. The browser receives an `HttpOnly` session cookie. Profile changes and sign-out require a CSRF token.

## Run locally

With Java 21, Maven, and Docker running, set `ACCOUNT_OIDC_CLIENT_SECRET` in your shell. For a fresh realm, generate it once and reuse the same value when restarting the stack.

```powershell
$env:ACCOUNT_OIDC_CLIENT_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
mvn -f microservices/accountManager/pom.xml clean verify
docker compose up --build -d keycloak account-manager frontend
```

Compose starts MySQL before AccountManager. Spring Boot runs [create_account_profile.sql](src/main/resources/db/create_account_profile.sql) on startup to create the table if needed. The Account vault uses a named volume and listens locally on port `3310` for database tools.

Open [the game](http://localhost:5173), choose **Sign in with Keycloak**, and use **Register** to create a login if needed. After sign-in, save a display name on the player profile page. Sign out, confirm in Keycloak, and sign back in. The display name should still appear. Gameplay uses the existing game login while its services are being migrated.

### Upgrade an existing local realm

Keycloak imports the realm configuration only on first startup. Keep the existing realm and users. In the `choose-your-fate` realm, create an OpenID Connect client called `account-manager` with **Client authentication** and **Standard flow** on, **Direct access grants** off, and **S256** for PKCE. Set the following URLs:

| Client setting | Local URL |
| --- | --- |
| Valid redirect URI | `http://localhost:5173/login/oauth2/code/keycloak` |
| Valid post logout redirect URI | `http://localhost:5173/` |

Set `ACCOUNT_OIDC_CLIENT_SECRET` to the secret shown on the client's **Credentials** tab before starting AccountManager. Disable the old `choose-your-fate-web` client after switching over. Enable **Realm settings → Login → User registration** if players should be able to register. To access the admin console on a fresh local Keycloak instance, set `KC_BOOTSTRAP_ADMIN_USERNAME` and `KC_BOOTSTRAP_ADMIN_PASSWORD` before its first start.

### Use the Vite dev server

Start `keycloak` and `account-manager` with Compose, then run `npm ci` and `npm run dev` in `choose-your-fate-frontend` with Node 24. Vite proxies the login, callback, profile, and logout requests on the same origin. Use `localhost:5173` to match the registered redirect.

## Profile API

| Request | Behavior |
| --- | --- |
| `GET /api/accounts/me` | Returns issuer, subject, username, and the saved profile. `profile` is null before the first save. |
| `PUT /api/accounts/me` | Accepts `{"displayName":"River Scout"}` and creates or updates the authenticated player's profile. The display name must be nonblank and at most 80 characters. |
| `GET /api/accounts/csrf` | Returns the CSRF token and the header and form parameter names needed for profile changes and sign-out. |

Profile reads require an AccountManager session. The exact issuer and subject identify the profile, even if the Keycloak username changes. A saved profile has a stable AccountManager `accountId` and a nullable `legacyAccountId` for existing character ownership.

## Link an existing game account

An operator can link a profile after verifying both the player's Keycloak identity and the legacy account they own. Verify the legacy numeric ID against the legacy account record and obtain the exact issuer and subject from Keycloak. The player can create their profile first by saving a display name. The API accepts display-name changes only.

In the **Account vault**, set `@issuer`, `@subject`, and `@legacy_id` to the verified values and run this transaction. Check that the selected row shows the expected legacy ID before committing. Roll back if there is no matching profile, a different link already exists, or MySQL reports a uniqueness violation.

```sql
START TRANSACTION;
UPDATE account_profile
SET legacy_account_id = @legacy_id
WHERE oidc_issuer = CAST(@issuer AS BINARY)
  AND oidc_subject = CAST(@subject AS BINARY)
  AND (legacy_account_id IS NULL OR legacy_account_id = @legacy_id);

SELECT account_id, legacy_account_id
FROM account_profile
WHERE oidc_issuer = CAST(@issuer AS BINARY)
  AND oidc_subject = CAST(@subject AS BINARY);
-- COMMIT after verifying the result, or ROLLBACK.
```

## Configuration

- `ACCOUNT_WEB_ORIGIN` is the browser origin, without a trailing slash. It defaults to `http://localhost:5173` and must match the Keycloak client URLs.
- Use `OIDC_ISSUER_URI` for the browser-facing Keycloak realm URL and `OIDC_BACKCHANNEL_ISSUER_URI` if AccountManager reaches that realm through a different address. Inside Compose, AccountManager connects to `http://keycloak:8080` for token exchange and public keys.
- For a custom database, configure `ACCOUNT_DB_URL`, `ACCOUNT_DB_USERNAME`, and `ACCOUNT_DB_PASSWORD`. Inside Compose, AccountManager connects to `account-vault:3306`. The default local database is `jdbc:mysql://127.0.0.1:3310/account_vault`.
- The profile flow uses a single AccountManager instance with server-memory sessions and a 30-minute idle timeout. Local Compose allows the session cookie over HTTP. Use HTTPS and `ACCOUNT_SESSION_SECURE=true` when deploying outside local development.

## Remaining integration

The gateway still needs a trusted way to check the session and pass the player identity to internal services. Verify and link existing accounts before migrating character ownership checks.
