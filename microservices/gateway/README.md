# API gateway

The gateway proxies the frontend and provides one protected test route at `GET /gateway/whoami`. It asks AccountManager to check the browser's session. When the check succeeds, the gateway forwards the verified AccountManager ID to a test handler listening only inside the gateway container. See the [AccountManager session check](../accountManager/README.md#how-other-microservices-use-the-login) for the response codes.

## Run locally

Set `ACCOUNT_OIDC_CLIENT_SECRET` as described in the [AccountManager setup](../accountManager/README.md#run-locally). Generate a separate secret for the gateway and keep both values local.

```powershell
$env:ACCOUNT_GATEWAY_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
mvn -f microservices/accountManager/pom.xml clean verify
docker compose --profile gateway up --build -d keycloak gateway
```

Compose starts the frontend, AccountManager, and the Account vault as dependencies. This test assumes the default Keycloak callback on `localhost:5173`.

1. Open [the frontend](http://localhost:5173) and sign in through Keycloak with a test user.
2. Save a display name to create an AccountManager profile.
3. In the same browser, open [the gateway test route](http://localhost:8083/gateway/whoami). Both URLs use `localhost`, so the browser sends the session cookie to the gateway too.
4. Open that test route in a private window. The gateway should return `401`. Signing in without saving a profile gives `403`.

The authenticated response looks like `{"accountManagerAccountId":"1"}`. Keep that ID in the AccountManager namespace. The demo has no gameplay routes or legacy account migration. The shared credential protects the local session check; a deployment needs encrypted, authenticated internal connections.

To enter the app through the gateway from the start, set `ACCOUNT_WEB_ORIGIN=http://localhost:8083` before starting Compose and open [localhost:8083](http://localhost:8083). On an existing Keycloak realm, also allow `http://localhost:8083/login/oauth2/code/keycloak` as a redirect URI and `http://localhost:8083/` as a post-logout redirect URI for the `account-manager` client.
