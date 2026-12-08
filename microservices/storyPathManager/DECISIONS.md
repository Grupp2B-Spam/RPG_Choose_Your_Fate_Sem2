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

## 2026-12-07 Join the account deletion saga, keyed by character

StoryPathManager takes part in the account deletion saga orchestrated by
AccountManager. Three mutations on the existing schema — `markForDeletion`,
`unmarkForDeletion`, `purgeDeleted` — flag, release and finally delete the
history one saga holds. Mutations rather than a REST endpoint, because this
service serves GraphQL and one feature is a poor reason to start serving two
shapes of contract.

The steps are keyed by `characterId`, not by account, and that is forced rather
than chosen. `character_owner` carries an issuer and subject as well as a
pre-Keycloak numeric `account_id`, with a CHECK constraint making them
alternatives — and no production code writes either. A step keyed on the account
would have matched nothing, returned success, and left the choice history behind:
the worst available failure, because the saga would report a clean deletion. The
character ids come from CharacterManager, the one participant that can find a
player's rows on its own.

The lock lives on `character_journey`, the single row per character that
everything else hangs off. `deletion_saga_id` is what makes it a lock rather than
a flag: only the saga that set it may clear the row or delete it. A character with
no choices yet gets a counter row created to hold the lock, so the saga has
something to mark and a first choice arriving later cannot land in a history that
is on its way out.

While a character is flagged, `storyPath` and `getChoicesAfter` refuse it in the
same words as a character the caller does not own. Saying "pending deletion"
instead would turn the flag into a way of asking whether an account is going away.
A `player-choice.made` event for a flagged character is rejected to the
dead-letter queue rather than dropped, so a choice arriving at that moment is
something somebody can find afterwards instead of a gap nobody can explain.

Purging deletes the choices first, then `character_owner`, then the counter row:
`player_choice` references `character_journey` without a cascade, and
`character_owner` maps a character to a Keycloak subject, which is personal data
whether or not anything currently writes it.

`ACCOUNT_DELETION` is a realm role held only by AccountManager's service account.
GraphQL is one endpoint, so the mutations cannot be separated from the queries by path;
`@PreAuthorize` on each operation decides which half of the schema a caller may
use, and the queries are now explicitly limited to USER and ADMIN.

Populating `character_owner` from the RabbitMQ consumer would make an
account-keyed step possible and is the better system. It is a contract change
against SceneManager, which does not send an owner today, and belongs to this
service's own work rather than to the deletion branch.
