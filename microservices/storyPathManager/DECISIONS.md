# StoryPathManager decisions

## 2026 12 07 Canonical GraphQL provider contract

Status: accepted. The authoritative StoryPathManager provider contract lives in
[provider contract](CONTRACT_DECISIONS.md)
with its matching SDL in [`storypath-manager.graphqls`](../contracts/storypath-manager.graphqls).
The service-local SDL remains a runtime copy because Spring GraphQL loads schemas
from the service classpath.

StoryPathManager continues to expose the existing GraphQL query and internal
gateway-header authentication. No gRPC or protobuf implementation is added.
The contract records the current event limitations rather than inventing fields:
scene labels and consequences are empty strings, story weight is zero, and the
description is `beat` with `choiceLabel` as fallback. These values are centralized
in `RecapJourneyContract` and used by the provider mapping.

The provider rejects recap data that cannot satisfy the GraphQL response type,
including non-positive/non-numeric choice IDs and blank descriptions. The raw
JWT-protected history remains available for such entries. This preserves the
working ingestion model and makes the consumer-facing limitation explicit.

Add a dated entry here when this provider contract changes or is superseded.

## 2026-12-07 Use the common Keycloak ownership contract for both queries

This entry supersedes the earlier shared-secret/account-ID recap query.
AccountManager and Keycloak retain login and browser session ownership. Recap
forwards the verified bearer token unchanged; StoryPath independently checks its
RS256 signature through configured JWKS, issuer, expiration, API audience and
USER/ADMIN permission. It reads realm/client roles using the same settings as
Recap and StoryContent. No gateway identity header authenticates a request.

`getChoicesAfter` now reuses the existing issuer-and-subject ownership SQL from
`storyPath`, returning `ownerSubject` on every page, including empty history.
The numeric-account filter and separate account lookup were removed. Pagination,
sequence assignment, choice ingestion and snapshot semantics are preserved.
Both services use `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI` and
`KEYCLOAK_AUDIENCE`; Recap uses port 8091 from the host and 8080 on the Compose
network, matching the actual provider.

No existing migration is edited and no ownership data is guessed. Legacy
numeric-only rows are denied until a trusted operator provides the verified
Keycloak issuer/subject. The obsolete nullable `account_id` column remains in
the migrated schema for compatibility but is never read for authorization.

Tests exercise real GraphQL HTTP, local RSA/JWKS verification and H2 ownership
SQL without Docker or external providers. Existing MySQL/RabbitMQ flow tests
were ported to the same bearer/subject contract and remain in CI.
