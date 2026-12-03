# Internal gateway identity: RecapManager and TextToSpeechManager

Updated 2026-12-03 to follow [AccountManager's session flow](../../accountManager/README.md#how-other-microservices-use-the-login).
The user approved a separate shared internal credential for these receivers.
It completes the downstream authentication boundary left open by the gateway demo;
it is not a claim that the gateway already implements gameplay routes.

## Login and request flow

1. AccountManager owns Keycloak login/registration, token exchange and the browser's
   `ACCOUNT_SESSION`. Keycloak tokens stay there.
2. The gateway checks that cookie through AccountManager's read-only
   `GET /api/accounts/gateway-session`, using `ACCOUNT_GATEWAY_SECRET` as described
   in its README. Only `204` with a verified `X-Account-Manager-Id` may proceed.
   A missing session/profile, rejected credential or unavailable check stops forwarding.
3. Before calling RecapManager, the gateway removes browser-supplied identity and
   credential headers. It supplies the verified ID and its separately provisioned
   internal credential below. Never expose this credential to frontend JavaScript.
4. RecapManager authenticates the internal credential, then accepts the ID. It
   retrieves StoryPath data and requires its owner to match that AccountManager ID
   before returning or generating a narrative. The local association does not
   replace the next fresh ownership check. No ADMIN permission or bypass is inferred.
5. Recap's StoryPath and TTS gRPC clients forward only the authenticated internal
   credential and the verified ID. TTS independently validates both before doing work.

## HTTP headers and gRPC metadata

```http
X-Gateway-Secret: <INTERNAL_GATEWAY_SECRET>
X-Account-Manager-Id: <verified AccountManager accountId>
X-API-VERSION: 2
```

gRPC uses `x-gateway-secret` and `x-account-manager-id` metadata. They are not
protobuf fields. Existing request bodies and endpoint versions are unchanged.
Each credential/identity header must occur exactly once. Account IDs are canonical
positive decimal values within signed BIGINT range, matching AccountManager's
database. They remain in the AccountManager namespace, even when a legacy numeric
ID has the same value. Do not send legacy IDs or Keycloak subjects as substitutes.

Browser cookies, Authorization bearer tokens and `X-Account-Roles` do not authenticate
these endpoints. The receiver's USER authority means only an authenticated internal
account context; it is not a role retrieved from Keycloak. Privileged operations
would require an explicit future contract. Supplying an ADMIN header grants nothing.

## Secrets and transport

| Setting | Used by |
| --- | --- |
| `INTERNAL_GATEWAY_SECRET` | Gateway's downstream sender and the Recap/TTS receivers; Recap forwards this credential over gRPC |
| `TTS_EVENT_SECRET` | TTS HTTP CloudEvent receiver and its trusted event-delivery component only |

Use a different value from both `ACCOUNT_GATEWAY_SECRET` and
`ACCOUNT_OIDC_CLIENT_SECRET`. These two services need neither AccountManager secret,
Keycloak credentials, an audience, subject allowlists nor PEM/JWKS settings.
Provision runtime values through repository/deployment secrets, not image build
arguments. Empty configured secrets accept no requests. The local profiles and
local Compose files agree on `local-internal-development-only` and
`local-event-development-only`; replace both for deployment.

Use encrypted, authenticated internal transport in deployment (TLS/mTLS or the
platform's equivalent). HTTP/h2c is for local development. A shared secret is a
trusted service credential: its holder can assert account IDs. Restrict its distribution
and network access, and configure the gateway to overwrite incoming assertions.
Rotate it consistently across senders and receivers; no expiry/refresh is provided
by this credential. AccountManager remains responsible for browser session validity.

## HTTP event delivery and RabbitMQ

TTS's `POST /events/recap` requires exactly one `X-Event-Secret` matching
`TTS_EVENT_SECRET`, plus the existing CloudEvent headers/body. The account credential
does not grant event-delivery access. No account ID is needed for event delivery.
The chosen Knative delivery component or an authenticated forwarding component
must inject this HTTP header; that platform configuration is outside these services.
Health endpoints remain unauthenticated and should be internal.

RabbitMQ messages contain no internal secrets, browser cookies or tokens.
Broker authentication and queue permissions remain separate and unchanged.

## Failures and verification

Missing/wrong credentials yield HTTP 401 / gRPC UNAUTHENTICATED. An authenticated
caller with missing, malformed or duplicate account IDs yields HTTP 403 / gRPC
PERMISSION_DENIED. Ownership denial is HTTP 403. No request in those cases may
generate a narrative/audio or return another account's saved narrative.

Tests cover actual HTTP/gRPC headers, credential rejection, absent/duplicate
identity, ownership and event-delivery separation. Obsolete JWT/JWKS tests were
removed. Live connection tests use real Recap/TTS, broker and storage; Ollama and
ElevenLabs remain test-only mocks. Login/session checks belong to AccountManager's
and the gateway team's tests, not these two services.

See [connection tests](../LIVE_CONNECTION_TESTS.md). Supply internal credentials
through private local configuration or deployment secrets. No gateway, AccountManager or
frontend implementation is changed here. The gateway team still needs to wire
the gameplay sender and the agreed internal credential.
