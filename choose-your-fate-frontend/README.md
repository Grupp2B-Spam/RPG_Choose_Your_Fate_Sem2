# Choose Your Fate frontend

React/TypeScript player client for the microservice APIs. The existing game screens are retained; the monolith's scene lookahead and character-path mutation calls are replaced by SceneManager requests.

## Authentication

The browser signs in through `/oauth2/authorization/keycloak`. AccountManager completes Keycloak's authorization-code flow and keeps the access token on the server. The browser sends the HttpOnly `ACCOUNT_SESSION` cookie using same-origin requests. It never reads the cookie or stores/sends a bearer token. The gateway checks the session and forwards a Keycloak token to each protected service, which remains responsible for authorization.

Logout obtains `/api/accounts/csrf` and submits the CSRF-protected AccountManager form. Gameplay requests send `X-Requested-With: XMLHttpRequest` for the gateway's existing write protection, and REST calls include `X-API-VERSION`.

After Keycloak sign-in, AccountManager redirects directly to `/account`, which displays the Keycloak email and loads the player's characters. No separate display-name form or saved profile is required. Old `/player-profile` bookmarks redirect to `/account`. Registration uses the link on Keycloak's hosted sign-in page; `/register` returns to that flow. The selected character ID is tab-scoped session storage, not an authentication credential.

## API calls

| Frontend operation | Same-origin endpoint | Owner |
| --- | --- | --- |
| Current profile | `GET /api/accounts/me` | AccountManager |
| Character overview | `GET /choose-your-fate/characters/all/view` | CharacterManager |
| Current character/location | `GET /choose-your-fate/characters/{id}` | CharacterManager |
| Available races | `GET /choose-your-fate/race-details` | CharacterManager's local definitions |
| Create character | `POST /choose-your-fate/characters` with `{ name, raceDetailsId }` | CharacterManager |
| Inventory and equipment | `GET /choose-your-fate/loadout/{id}` | CharacterManager |
| Scene text and choices | `GET /scenes/{id}` | SceneManager |
| Prefetch destinations | `GET /scenes/{id}/nextscenes`, then destination scene reads | SceneManager |
| Make a choice | `POST /scenes/{id}/choices/{choiceId}` with `{ characterId: "<id>" }` | SceneManager |
| Recap / optional narration | `POST /choose-your-fate/ai/ask`, version `2`, with `{ characterId, requestType: "PATH_SUMMARY", audio }` | RecapManager |

Character/other REST requests use version `1`; recap uses version `2`. Ownership is not supplied as an account ID by the browser. Character creation is offered unless the service explicitly returns `canCreateMoreCharacters: false`; its current null value supplies no creation-limit decision. The service still authorizes and validates creation. Missing chapter names are displayed using the chapter ID.

Choice navigation waits for the server's receipt and follows its `nextSceneId`. Prefetching is optional and cannot commit a choice. If an accepted choice's destination read fails, **Load next scene** retries only the read, avoiding another publication. In-flight buttons are disabled. The frontend does not automatically retry choice POSTs after uncertain network failures.

Recap and audio requests remain REST calls to RecapManager. The browser does not call internal StoryPath/TTS GraphQL endpoints, consume RabbitMQ, retrieve blobs from the monolith, or invent an identity header. READY audio uses TTS's returned signed URL in an audio player. That URL authorizes the object download; it does not require the AccountManager cookie to be sent to MinIO. PENDING can be checked by requesting audio again.

## Run and verify

Use Node.js 24 and the committed npm lockfile:

```powershell
npm ci
npm run dev
```

Run these commands from `choose-your-fate-frontend`. Vite proxies gameplay requests to the existing gateway at `127.0.0.1:8083` and the AccountManager login/profile routes to `127.0.0.1:8092`. Its strict development port is 5173. AccountManager's configured web origin and Keycloak redirect URI must match the browser entry point; this frontend does not change those service settings.

For Docker, enter the application through the gateway at `http://localhost:8083`, rather than the frontend's direct container port. Root Compose includes the gateway using the `gateway` profile. A running frontend alone cannot authenticate requests to services that accept bearer tokens rather than browser cookies.

```powershell
npm test
npm run lint
npm run build
```

The nine request-contract tests use Node's test runner and substitute fetch responses. They check cookie credentials, Keycloak email without a separate profile, actual endpoint/body contracts, recap versioning, signed audio URLs, and failure handling. They do not prove a running gateway or service deployment works and do not call Ollama or ElevenLabs.

## Current integration status and remaining limits

The unfinished [microservice report](<../Choose Your Fate - DLS Mandatory 1 (SWAMP).md>) describes the intended boundaries, while the [database report](<../Databases exam report.md>) explains the former monolith flow. Actual controller contracts take precedence over draft endpoint descriptions.

- **Gateway routing has been extended with approval.** Character, race, loadout and `/scenes/` routes now use its existing session check and forward the server-held Keycloak token. Other domain routes remain unavailable. Restart the gateway with the updated template and rebuild the frontend before testing. The frontend never extracts the token.
- **The scene projection fields differ.** SceneIndexer writes `name`/`description`; SceneManager currently reads `title`/`text`. If it returns null text, the UI reports that playable scene content is missing. It does not retrieve administrator-only authoring content as a fallback.
- **Recap/StoryPath ownership is aligned.** Both validate the forwarded Keycloak token, StoryPath checks the trusted issuer/subject ownership binding, and its recap page returns `ownerSubject`. A trusted binding must exist for the character before its history or recap can be read; numeric-only legacy bindings do not grant access.
- **SceneManager ownership validation is incomplete.** The gateway requires a signed-in Keycloak session, but SceneManager currently does not validate the forwarded JWT or check that the supplied character belongs to that player. Routing does not add that domain authorization. This remains work for the SceneManager team.
- **Progress persistence is a backend event workflow.** SceneManager publishes choices, but CharacterManager's current consumers do not apply player-choice events to its scene position. In-session navigation follows SceneManager receipts; re-opening Play still uses CharacterManager's reported location. No frontend write to the obsolete character-path endpoint is used to conceal that gap.

The frontend migration and approved gateway routing preserve the existing screens. The subsequently approved StoryPath/Recap correction aligns Keycloak ownership and endpoint settings. Scene projection, choice authorization and progress-consumer gaps remain for their responsible teams.

## Frontend decisions ? 7 December 2026

- Keep the existing screens and replace obsolete API contracts rather than redesign gameplay.
- Keep authentication on AccountManager and the gateway. Same-origin cookie requests avoid a browser token store and leave service token verification unchanged.
- Read races and loadout from CharacterManager rather than the administrator-only authoring API. Current service DTOs are used, including null chapter names and the unspecified creation-limit flag.
- Treat a choice receipt as acceptance, not proof that all asynchronous consumers have finished. Navigate using the returned destination; never reproduce the monolith's character-path write from the browser.
- Keep narration behind RecapManager, using its version 2 response and signed audio URL. Internal GraphQL and message contracts remain outside the frontend.

## Direct Keycloak login ? 7 December 2026

The complete player flow is Keycloak sign-in ? AccountManager callback and HttpOnly
`ACCOUNT_SESSION` ? `/account` ? CharacterManager's owned-character overview and
creation endpoint. AccountManager requests the `email` OIDC scope and returns that
claim from `/api/accounts/me`; the frontend displays it without storing another
display name. A missing email displays a generic signed-in label rather than
forcing another registration step. Ownership remains based on the verified Keycloak
subject, never the displayed email or a browser-supplied account ID. Failed login
shows a retry link instead of repeatedly redirecting to the identity provider.
