# Postman: local microservices

Import `Choose Your Fate.postman_collection.json` into Postman. Start the services from the repository root with `docker compose --profile prod up --build -d`. The Account Manager requests use the frontend origin on port 5173, so also start the frontend as described in its README, or change `account_url` to your configured application origin. The collection variables contain local URLs and example IDs; change them as needed. No credentials are included.

## Keycloak bearer login for Story Content

1. In Keycloak's admin console for the `choose-your-fate` realm, enable the existing public `choose-your-fate-web` client if it has been disabled. Add `https://oauth.pstmn.io/v1/browser-callback` to that client's **Valid redirect URIs**. Existing realms are not updated by editing the realm import file. If you choose a different Postman callback, register that exact URL instead.
2. Select **Admin endpoints ? Story Content**, open **Authorization**, and verify the OAuth 2.0 settings: Authorization Code (With PKCE), SHA-256, client ID `choose-your-fate-web`, scope `openid`, and the configured callback. Use **Authorize using browser** and **Get New Access Token**, sign in, and select **Use Token**. The user needs the `ADMIN` role for authoring endpoints.
3. Send a request in that folder. Repeat token acquisition when it expires. Postman tokens are sensitive; do not share or commit them.

The Keycloak bearer token is for direct Story Content requests; it does not create an Account Manager session.

## Account Manager session

1. Open the application at its configured origin (normally `http://localhost:5173`), sign in with Keycloak, and use your browser's developer tools to find the `ACCOUNT_SESSION` cookie for localhost. It is an HttpOnly cookie and is not accessible to JavaScript.
2. In Postman, use **Cookies** to add `ACCOUNT_SESSION` for `localhost`, using that cookie's value. Treat it as a password. Keep `account_url` on the same host as the cookie and the configured origin.
3. Run **Current profile**. To update it, run **Get CSRF token** first in the same Postman session, then **Update profile**. The CSRF request stores the header name and token in collection variables. The session and CSRF token expire; acquire them again when necessary.

## Service limitations

Scene and Character Manager requests use the exposed local service ports and do not currently use the Keycloak session. A scene choice publishes an event. Character creation and account-specific listing accept a numeric account ID supplied by the caller; they do not derive or validate it from the Keycloak session. Set `legacy_account_id` to the intended character account ID and choose an existing race ID. Account Manager exposes `legacyAccountId` only for profiles that have been linked; its `accountId` is a separate identifier and should not be assumed to match. The character creation service calls `sp_create_character`, but no migration defining that procedure was found in the character service, so creation on a fresh database may fail until it is provided. Recap Manager and Text to Speech Manager use Keycloak bearer tokens. Their requests are under **Public endpoints** and need a token as described below.

These examples are for local development. Do not expose the direct service ports publicly. Some endpoints need existing data, the relevant Docker profile, or additional services such as Ollama. A fresh Keycloak realm is imported only when its data store is initialized.

## Recap and text-to-speech login

In **Public endpoints**, open the Recap Manager or Text to Speech Manager folder and request a Keycloak access token using the same OAuth setup described above. Recap requests require the `USER` role; the TTS GraphQL requests accept `USER` or `ADMIN`. Recap also checks character ownership, and requests may fail if StoryPathManager or other dependencies are unavailable. TTS speech generation depends on its configured storage, messaging and provider and may incur provider usage. GraphQL can return HTTP 200 with an `errors` field, so inspect the response body.

## Collection organization

**Public endpoints** contains player and health requests. Some require an account session or bearer token; Character and Scene Manager's direct local ports currently do not enforce user roles. **Admin endpoints** contains the Story Content authoring routes that enforce the `ADMIN` role. Changing a folder in Postman does not change server-side access control.

The repository also contains a Postman workspace representation under `postman/postman/collections`. Both it and the importable JSON use the same public and admin folders.

## Endpoint coverage

The collection includes the application HTTP controller routes for Account Manager, Story Content, Scene Manager, Character Manager and Recap Manager, plus the public GraphQL operations and health endpoints for Text to Speech. Keycloak handles its OAuth login in the browser. Account Manager's internal gateway-session endpoint and the TTS internal CloudEvent delivery endpoint are service-to-service interfaces, not public application endpoints; the local Scene dashboard is developer tooling and is not included. Actuator documentation and third-party infrastructure APIs are also outside this collection.

POST, PUT and DELETE requests can modify local data. Replace the example IDs, JSON fields and account ID with valid values for your database. The `{{$guid}}` idempotency key generates a new operation ID on each send; use the same fixed UUID when retrying the same operation. Some routes can fail because their service dependencies, identity integration, seed data, or stored procedures are not yet available.
