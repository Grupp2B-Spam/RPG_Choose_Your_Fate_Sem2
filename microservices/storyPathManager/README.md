# Story Path Manager

Story Path Manager is a Java 21 Spring Boot service. It records player choices from RabbitMQ in its own MySQL database and serves a character's history through authenticated GraphQL. RabbitMQ delivers individual choices, and consumers can request either the full history or the choices after their own saved checkpoint.

## Run with root Docker Compose

From the repository root, start Story Path Manager, its MySQL database, and the shared RabbitMQ broker:

```powershell
docker compose up --build -d storypath-manager
```

Run `docker compose up --build -d` for the default stack, or `docker compose --profile prod up --build -d` to include Recap Manager. On the Compose network, Recap Manager defaults to `http://storypath-manager:8080/graphql`. From the host, Story Path Manager is available at `http://localhost:8091/graphql`.

StoryPath and Recap use the same configured Keycloak realm and API audience. Recap forwards the verified bearer token; StoryPath validates it independently and authorizes the character using its issuer/subject ownership binding. Numeric AccountManager IDs and internal identity headers are not used.

### Keycloak configuration for both history queries

Configure `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI` and
`KEYCLOAK_AUDIENCE` in the same private root `.env` used by RecapManager.
The issuer must exactly match `iss` in the token; the JWKS endpoint must be
reachable from the service. Compose passes these settings to both services.
`KEYCLOAK_ROLE_SOURCE` defaults to `realm`; `client` and `both` use
`KEYCLOAK_ROLE_CLIENT_ID` in the same way as Recap/StoryContent.

Both queries require a signed, unexpired token with USER or ADMIN permission.
Neither role bypasses character ownership. The JWT is not sent through RabbitMQ.
Missing required issuer/audience configuration fails startup rather than enabling
a shared-secret fallback. For IDE runs, use a host-reachable JWKS URL rather than
Docker DNS. No local signing keys or runtime identity mocks are installed.

MySQL is available locally on port `3311`, and Flyway initializes and updates
its schema. RabbitMQ uses port `5672`, with management on `15672`.

### Bind a character to its owner

Use a verified Keycloak subject and issuer. The character ID must match the one in incoming events. Ownership is provisioned in this service's database by a trusted operator.

```powershell
docker compose exec storypath-db mysql -u storypath -p storypath
```

```sql
INSERT INTO character_owner (character_id, issuer, subject)
VALUES ('char-123', 'http://localhost:8082/realms/choose-your-fate', 'verified-keycloak-subject');
```

Choices may be ingested before ownership is provisioned. The history becomes readable after the binding exists. This model assumes character IDs are permanent and belong to one owner.

## RabbitMQ event contract

The service declares the durable `storypathmanager.history` queue and binds it to the `scenemanager.events` topic exchange with routing key `player-choice.made`. Use `STORYPATH_CHOICE_QUEUE` to configure the queue name. The exchange and event envelope come from the [Scene Manager contract](../contracts/scene-manager.asyncapi.yaml).

For a local smoke check, publish a persistent message to that exchange and routing key in the RabbitMQ management UI. Use a fresh UUID for each gameplay occurrence.

```json
{
  "eventId": "0f9c2d1e-7a41-4f0c-9d8e-3b2a1c5e6f70",
  "eventType": "player-choice.made",
  "occurredAt": "2026-11-17T13:42:01.284Z",
  "schemaVersion": 1,
  "payload": {
    "characterId": "char-123",
    "sceneId": "inn",
    "sceneVersion": 7,
    "choiceId": "trust",
    "choiceLabel": "Trust the innkeeper",
    "beat": "You chose to trust the innkeeper.",
    "destinationSceneId": "road"
  }
}
```

Publishers may send string or integral IDs. A terminal choice can have a null destination. The listener acknowledges a delivery after commit and accepts an identical event ID only once. Malformed events, conflicting reuse of an event ID, and failures that exhaust listener retries go to the configured queue's `.dead` companion. SQLite data from the prototype requires a separate import to appear in the Java service.

## GraphQL history

Send a POST to `/graphql` with `Authorization: Bearer <access-token>` and the following query and variables.

```graphql
query History($character: ID!, $after: ID!, $snapshot: ID) {
  storyPath(characterId: $character, afterSequence: $after, snapshotSequence: $snapshot, limit: 100) {
    characterId
    snapshotSequence
    hasMore
    choices { sequence eventId occurredAt sceneId sceneVersion choiceId choiceLabel beat destinationSceneId }
  }
}
```

```json
{"character":"char-123","after":"0"}
```

- Start at `"0"` for the whole history, or use the sequence from the last processed choice to get newer entries. Sequences are decimal strings.
- While `hasMore` is true, use the last choice's sequence as `after` and include the first response's `snapshotSequence` as `snapshot`. Choices committed later appear on the next read that starts a fresh snapshot. Sequence follows ingestion order, so a late delivery is still returned after a saved checkpoint.
- An authorized character with no newer choices gets an empty page. Requests for another owner's history return a GraphQL `FORBIDDEN` error. A missing or invalid access token returns HTTP 401.

## Recap Manager GraphQL contract

The `getChoicesAfter` query accepts Recap Manager's `Int` character ID, positive
page size up to 1000, and `Long` cursors. Send cursors as decimal strings and use
`snapshotSequence: "0"` for the first page. Carry the returned snapshot across
later pages. Every successful page returns `ownerSubject`, the verified owner's
exact Keycloak subject, including empty pages.

Send `Authorization: Bearer <access-token>` on every page. Recap forwards the
same token its resource server validated; StoryPath validates signature, issuer,
expiration and API audience again. Ownership is checked using both `iss` and
`sub`. Old `X-Gateway-Secret` and `X-Account-Manager-Id` headers cannot authenticate
or select another owner. An owner mismatch returns GraphQL `FORBIDDEN` rather
than an empty successful history.

Use the issuer/subject binding shown above. Existing numeric-only legacy rows
are deliberately denied until a trusted operator adds verified Keycloak identity
values. Existing migrations and journey data are preserved; no automatic identity
conversion or database reset is required.

Host-based Recap defaults to `http://localhost:8091/graphql`; Compose uses
`http://storypath-manager:8080/graphql`. `STORYPATH_GRAPHQL_URL` can override either.
Deployed connections should use the deployment's HTTPS endpoint.

Recap Manager's character and choice IDs are positive GraphQL `Int` values. A character is looked up by the decimal string of that integer, so publish that same ID in RabbitMQ. Recap descriptions use `beat`, falling back to `choiceLabel`. Scene labels and consequences are empty strings, and story weight is zero, because the stored event has no corresponding fields. If a choice ID cannot be represented as a positive `Int` without changing its identity, or a choice has no description, the recap query returns `FAILED_PRECONDITION`. The original entry remains available through the JWT history query.

[StoryPathManager provider contract](CONTRACT_DECISIONS.md)

The service-local GraphQL SDL mirrors the canonical schema in
`microservices/contracts/storypath-manager.graphqls`.

## Verify

Name new Flyway SQL migrations `migration_<number>__<description>.sql`, using the next migration number.

Run `mvn verify` with Java 21 and Docker available. The self-contained
`mvn -Dtest=RecapOwnershipContractTest test` runs actual GraphQL HTTP, local JWT/JWKS
validation and H2 ownership SQL without Docker or external providers. The existing
MySQL/RabbitMQ flow tests now use the same bearer/subject contract.

The integration tests use temporary RabbitMQ and MySQL containers and a local test signing key. They exercise event ingestion, deduplication, dead-lettering, JWT and ownership checks, concurrent writes, and paging while new events arrive.
