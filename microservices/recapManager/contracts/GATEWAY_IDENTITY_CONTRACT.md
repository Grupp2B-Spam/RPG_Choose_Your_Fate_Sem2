# Keycloak bearer authentication: RecapManager and TextToSpeechManager

Updated 2026-12-04 to mirror StoryContentManager's resource-server setup and
[AccountManager's current session flow](../../accountManager/README.md#how-other-microservices-use-the-login).
This supersedes the shared-secret/identity-header contract.

## Login and forwarding

AccountManager owns login, registration, token exchange and browser sessions.
The gateway verifies the session through AccountManager, receives `X-Access-Token`,
and forwards the access token as `Authorization: Bearer <access-token>`.
These two services neither issue tokens nor implement login endpoints.

Recap verifies the token before accepting its HTTP request. Its GraphQL clients
forward that same verified bearer token to StoryPathManager and TTS. TTS validates
it independently before looking up or creating speech work. No cookie, trusted
account header, role header or shared internal secret authenticates those calls.

## Validation and permissions

Both services use Spring Security's Nimbus JWT decoder with the same configuration
semantics as StoryContentManager: validate signature against configured JWKS,
issuer, expiry/not-before and the configured audience. Keys are fetched lazily and
cached; startup does not need Keycloak discovery or a Keycloak request per call.
Only the configured JWKS endpoint is used; token-supplied key locations are ignored.

Realm roles come from `realm_access.roles`. The optional role source/client settings
also support `resource_access.<client>.roles`, matching StoryContentManager.
Recap and TTS accept USER or ADMIN for their business endpoints. Recap still
requires character ownership; ADMIN does not bypass that check. Swagger remains
public and TTS health probes remain public. Invalid tokens return 401; missing
application permissions return 403. No bearer credentials enter RabbitMQ messages.

## Runtime configuration

| Setting | Meaning |
| --- | --- |
| `KEYCLOAK_ISSUER_URI` | Exact public realm issuer appearing in `iss` |
| `KEYCLOAK_JWK_SET_URI` | Reachable endpoint for the realm's public signing keys |
| `KEYCLOAK_AUDIENCE` | Expected API audience; configure the realm's audience mapper |
| `KEYCLOAK_ROLE_SOURCE` | `realm` (default), `client` or `both` |
| `KEYCLOAK_ROLE_CLIENT_ID` | Client whose roles to read when enabled |
| `KEYCLOAK_LOCAL_JWK_SET_URI` | Optional host-side JWKS override for IDE runs |

The supplied issuer, JWKS and audience values are kept in the ignored root `.env`.
Compose passes them into both applications. Local IDE launchers load that same file;
the local profile derives the host-reachable JWKS URL from the issuer unless a local
override is supplied. Compose explicitly supplies the container-reachable endpoint
for either profile. Issuer validation always compares the public issuer, regardless
of which address is used to retrieve keys. Deployment injects the configured values;
the image build needs no realm or provider credentials.

## Character ownership uses Keycloak subject

Recap compares StoryPath's `ownerSubject` directly with the verified token's `sub`.
It is an opaque, case-sensitive identifier within the configured Keycloak issuer;
it is never parsed as a numeric AccountManager ID, username or email. The service
trusts one configured issuer, just like StoryContentManager. StoryPath must return
the owning subject on every page, including empty history, and authorize the token.
Missing or mismatched subjects deny access before narrative generation or retrieval.
No custom account-ID claim, identity header or AccountManager lookup is needed.

Migration V5 replaces the legacy numeric ownership column with `owner_subject`.
Existing subjects are unknown until a fresh, authorized StoryPath read establishes
them; numeric IDs are never reinterpreted as Keycloak subjects. Saved narratives,
checkpoints and pending outbox messages remain intact. Historical migrations and
the original initialization SQL are unchanged. TTS owns no character records.

## Event delivery and tests

`POST /events/recap` retains its separate `X-Event-Secret` matching `TTS_EVENT_SECRET`.
That authenticates Knative's event-delivery component, not players. RabbitMQ keeps
its broker credentials and unchanged message bodies. This HTTP delivery secret is
not a replacement for JWT authentication on GraphQL.

Unit/workflow tests substitute only their authentication boundary when needed.
Connection tests generate ephemeral RSA keys, publish their public JWKS over HTTP,
and test signature, issuer, audience, expiry and role validation. CI's separate TTS
process uses that test-only signing authority; Recap validates and forwards its signed
token to the real TTS receiver. The fixture is not a real Keycloak deployment/login
test. Ollama and ElevenLabs remain mocked; no production signing keys or provider
credentials are used.
