# AccountManager

AccountManager signs players in with Keycloak and stores their game profiles in the MySQL Account vault. AccountManager exchanges the authorization code and keeps the tokens in its server-side session. The browser receives an `HttpOnly` session cookie. Profile changes and sign-out require a CSRF token.

## How Keycloak is used

1. **Sign in with Keycloak** opens AccountManager's `/oauth2/authorization/keycloak` route. AccountManager starts an OpenID Connect Authorization Code flow with PKCE and redirects the player to Keycloak to sign in or register.
2. Keycloak returns the authorization code to `/login/oauth2/code/keycloak`. AccountManager exchanges the code using the confidential `account-manager` client and validates the ID token. The browser receives the `ACCOUNT_SESSION` cookie and redirects directly to `/account`, which loads characters through the gateway.
3. The browser sends the cookie with API requests. The gateway checks the session with AccountManager and forwards its server-held Keycloak access token to the gameplay service. The account page displays the email from the OIDC identity; it requires no saved display-name profile. A legacy profile can still be read through the profile API, but it does not determine character access.
4. On sign-out, AccountManager ends the local session and redirects the player to Keycloak to confirm sign-out there as well.

## Run locally

With Docker running, set `ACCOUNT_OIDC_CLIENT_SECRET` in your shell. For a fresh realm, generate it once and reuse the same value when restarting the stack. The Dockerfile builds the JAR in a Maven/Java 21 build stage; no host Java/Maven installation or prebuilt JAR is needed.

```powershell
$env:ACCOUNT_OIDC_CLIENT_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
docker compose up --build -d keycloak account-manager frontend
```

Compose starts MySQL before AccountManager. Spring Boot runs [create_account_profile.sql](src/main/resources/db/create_account_profile.sql) on startup to create the table if needed. The Account vault uses a named volume and listens locally on port `3310` for database tools.

Open [the game](http://localhost:5173); it redirects to Keycloak sign-in. Use **Register** on Keycloak if needed. Successful sign-in opens `/account`, displays the Keycloak email, and loads the owned characters from CharacterManager. New characters are created there using the same session-cookie/gateway flow. No legacy game login or extra display-name setup is used.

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
| `GET /api/accounts/me` | Returns issuer, subject, username, email from the OIDC identity, and any legacy saved profile. `profile` is null before the first save. |
| `PUT /api/accounts/me` | Accepts `{"displayName":"River Scout"}` and creates or updates the authenticated player's profile. The display name must be nonblank and at most 80 characters. |
| `GET /api/accounts/csrf` | Returns the CSRF token and the header and form parameter names needed for profile changes and sign-out. |

Profile reads require an AccountManager session. The exact issuer and subject identify the profile, even if the Keycloak username changes. A saved profile has a stable AccountManager `accountId` and a nullable `legacyAccountId` for existing character ownership.

## How other microservices use the login

The [gateway](../gateway/README.md) checks AccountManager sessions before forwarding a request to a service. The answer carries the player's **access token**, which the gateway sets as `Authorization: Bearer` on the way in, so the receiving service validates the credential itself instead of trusting the gateway. Gameplay still uses the legacy login while those services are being integrated.

The gateway sends the browser's session cookie and its own shared credential to a read-only AccountManager endpoint on the Compose network.

```http
GET /api/accounts/gateway-session HTTP/1.1
Host: account-manager:8092
Cookie: ACCOUNT_SESSION=<value from the browser request>
X-Gateway-Secret: <gateway credential>
```

| AccountManager response | Gateway behavior |
| --- | --- |
| `204` with `X-Access-Token` | Forward the request with that token as a bearer credential. |
| `401` | Reject the request. The player needs to sign in. |
| `403` | Reject the request. The gateway credential is invalid. A separate saved profile is not required. |
| Timeout, upstream error, or unexpected response | Return `503` and skip the downstream request. |

The gateway drops every header the browser sent before setting the ones it forwards, so a smuggled `Authorization` cannot survive the hop. **No identity header crosses**: an account ID would be an assertion the receiving service has no way to check, and the token exists precisely so that it does not have to. Resolving the token here also refreshes it when it has expired, so a long-lived session does not start handing out credentials the services reject.

Gameplay services will still need their own rules, such as character ownership checks, and an authenticated internal connection to the gateway. AccountManager generates IDs in its own database, so keep them separate from the numeric IDs used for legacy character ownership.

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

## Deleting an account

AccountManager orchestrates account deletion across CharacterManager, StoryPathManager
and RecapManager. It runs in two phases with a grace period between them, and the two
phases are not the same kind of thing.

**Phase 1 runs inside the request and every step can be undone.** The Keycloak user is
disabled, then each participant is asked to flag its rows `PENDING_DELETION`. That flag is
a lock, not a soft delete: a flagged row belongs to an unfinished saga, and normal reads
must behave as though it were gone. If any participant refuses or times out, the
orchestrator unflags whatever it had already flagged, re-enables the Keycloak user and
answers `502`. Nothing is deleted, and the account is exactly as it was.

**Phase 2 runs after the grace period and undoes nothing.** Each participant hard-deletes
what it flagged, then AccountManager removes its own profile row and the Keycloak user. A
failure is retried on the next sweep; after `ACCOUNT_DELETION_MAX_PURGE_ATTEMPTS` it stops
and logs at ERROR, because a half-deleted account is the one outcome nobody should first
hear about from the person it happened to.

A scheduled sweep also rolls back sagas that stopped moving mid phase 1. Phase 1 runs
inside an HTTP request, so a restart partway through would otherwise leave participants
flagged with nobody left to unflag them, and nothing about that state draws attention to
itself.

| Method | Path | Who may call it |
|---|---|---|
| `POST` | `/api/accounts/me/deletion` | the signed-in account holder |
| `POST` | `/api/accounts/me/characters/{id}/deletion` | the signed-in account holder |
| `GET` | `/api/accounts/me/deletion` | the signed-in account holder |
| `POST` | `/api/accounts/deletion/cancel` | anyone holding the one-time token |
| `GET` | `/api/accounts/deletion/{sagaId}/receipt` | anyone presenting `X-Gateway-Secret` |

### Cancelling

The request answers with a one-time cancellation token, shown once and never retrievable.
It exists because phase 1 disables the Keycloak user: the one person entitled to call the
deletion off is the one person who can no longer sign in to do it. The cancel endpoint
therefore accepts the token without a session, and only the token's SHA-256 is stored.

Cancelling runs every compensation with nothing having failed, which is the only way to
watch the rollback path work rather than read about it.

```bash
curl -X POST http://localhost:8092/api/accounts/deletion/cancel   -H 'Content-Type: application/json'   -d '{"sagaId":"<saga>","token":"<token>"}'
```

### The receipt

After the data is gone, AccountManager keeps a row saying that account *X* was deleted on
date *Y* by saga *Z*, with which participants confirmed. It carries no personal data — the
account id is a surrogate that now points at nothing. A deletion has to be provable, and a
deleted row proves nothing.

### Deleting one character

The same machinery at a smaller granularity, and it closes a real gap rather than showing
the pattern twice: CharacterManager's own delete publishes nothing, while StoryPathManager
and RecapManager both key data on the character id, so deleting a character directly
orphans its path and its recaps permanently. A character-scoped saga leaves the Keycloak
user alone.

## Configuration

- `ACCOUNT_WEB_ORIGIN` is the browser origin, without a trailing slash. It defaults to `http://localhost:5173` and must match the Keycloak client URLs.
- Use `OIDC_ISSUER_URI` for the browser-facing Keycloak realm URL and `OIDC_BACKCHANNEL_ISSUER_URI` if AccountManager reaches that realm through a different address. Inside Compose, AccountManager connects to `http://keycloak:8080` for token exchange and public keys.
- For a custom database, configure `ACCOUNT_DB_URL`, `ACCOUNT_DB_USERNAME`, and `ACCOUNT_DB_PASSWORD`. Inside Compose, AccountManager connects to `account-vault:3306`. The default local database is `jdbc:mysql://127.0.0.1:3310/account_vault`.
- Database connections use an unpooled `DriverManagerDataSource`, matching RecapManager. Connections open on demand and close after use; Spring still manages connections for repository transactions. This removes the idle Hikari pool while evaluating local memory usage. See [the decision log](ACCOUNT_MANAGER_DECISIONS.md).
- The deletion grace period is `ACCOUNT_DELETION_GRACE_PERIOD`, an ISO-8601 duration defaulting to `P30D`. Set `PT30S` to demonstrate the second phase; thirty days is the number the feature is for, and a hard-coded month would mean phase 2 exists only in the code.
- `ACCOUNT_DELETION_STEP_TIMEOUT` (default `PT5S`) bounds each participant call. A timeout and a refusal are the same thing to the saga: the step did not happen, so the earlier ones are undone.
- `ACCOUNT_DELETION_SWEEP_INTERVAL` (default `PT30S`) is how often the scheduler looks for sagas to purge or roll back, and `ACCOUNT_DELETION_STALL_TIMEOUT` (default `PT2M`) is how long a saga may sit mid-flight before the sweep assumes nobody is driving it.
- `ACCOUNT_DELETION_CHARACTER_MANAGER_URI`, `ACCOUNT_DELETION_STORY_PATH_MANAGER_URI` and `ACCOUNT_DELETION_RECAP_MANAGER_URI` locate the participants. They default to the ports Compose publishes on the host so a service started from an IDE needs no extra configuration.
- Deletion needs a Keycloak service account: the `account-manager` client must have service accounts enabled, the realm role `ACCOUNT_DELETION`, which every participant's internal deletion endpoint requires, and the `realm-management` role `manage-users`, which is how the saga disables and finally removes the user. The realm file ships all three; a realm imported before this change has none of them, and the first deletion then fails at the first step with a 403 that looks like a bug in the participant.
- The profile flow uses a single AccountManager instance with server-memory sessions and a 30-minute idle timeout. Local Compose allows the session cookie over HTTP. Use HTTPS and `ACCOUNT_SESSION_SECURE=true` when deploying outside local development.
