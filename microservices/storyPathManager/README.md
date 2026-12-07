# Story Path Manager

Story Path Manager is a Java 21 Spring Boot service. It records player choices from RabbitMQ in its own MySQL database and serves a character's history through authenticated GraphQL. RabbitMQ delivers individual choices, and consumers can request either the full history or the choices after their own saved checkpoint.

## Run with root Docker Compose

From the repository root, start Story Path Manager, its MySQL database, and the shared RabbitMQ broker:

```powershell
docker compose up --build -d storypath-manager
```

Run `docker compose up --build -d` for the default stack, or `docker compose --profile prod up --build -d` to include Recap Manager. On the Compose network, Recap Manager defaults to `http://storypath-manager:8080/graphql`. From the host, Story Path Manager is available at `http://localhost:8091/graphql`.

The root stack uses the same `INTERNAL_GATEWAY_SECRET` setting for both services. Configure a shared value for deployment. Before requesting a recap, bind the character to its verified AccountManager ID in the Story Path database.

### Enable the JWT history query

Set the issuer exactly as it appears in the access token and configure a JWKS address the container can reach. For example, start Keycloak through the root stack's internal address:

```powershell
$env:STORYPATH_JWT_ISSUER = "http://localhost:8082/realms/choose-your-fate"
$env:STORYPATH_JWK_SET_URI = "http://keycloak:8080/realms/choose-your-fate/protocol/openid-connect/certs"
docker compose up --build -d keycloak storypath-manager
```

The JWT query expects an RS256 access token with `typ=Bearer` and the configured audience, which defaults to `storypathmanager`. MySQL is available locally on port `3311`, and Flyway initializes and updates its schema. The shared RabbitMQ broker uses port `5672` and its management UI uses port `15672`. See [runtime configuration](src/main/resources/application.yml) for environment variables when running the Maven-built JAR with an existing broker or database.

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

The `getChoicesAfter` query accepts Recap Manager's `Int` character ID, positive page size up to 1000, and `Long` cursors. Send cursors as decimal strings and use `snapshotSequence: "0"` for the first page. Carry the returned snapshot across later pages. Every successful page includes the verified owner's AccountManager ID, including empty pages.

Set `INTERNAL_GATEWAY_SECRET` on Story Path Manager to the same privately configured value used by the trusted caller. Send exactly one `X-Gateway-Secret` and one `X-Account-Manager-Id` header. The latter must be a canonical positive decimal AccountManager ID in signed BIGINT range. The query checks it against the service's trusted binding before reading any choices. Full local URLs depend on where the caller runs. A host-based caller can use `STORYPATH_GRAPHQL_URL=http://localhost:8091/graphql`. Containers need a URL reachable from their network.

Bind a verified AccountManager ID to the character that appears in the events. For a character with no existing ownership binding, a trusted operator can insert an account-only row:

```sql
INSERT INTO character_owner (character_id, account_id) VALUES ('7', 42);
```

For a character with an existing JWT binding, first verify that the AccountManager ID and the existing issuer and subject identify the same owner. Add the account to that row:

```sql
UPDATE character_owner SET account_id = 42 WHERE character_id = '7' AND account_id IS NULL;
```

Recap Manager's character and choice IDs are positive GraphQL `Int` values. A character is looked up by the decimal string of that integer, so publish that same ID in RabbitMQ. Recap descriptions use `beat`, falling back to `choiceLabel`. Scene labels and consequences are empty strings, and story weight is zero, because the stored event has no corresponding fields. If a choice ID cannot be represented as a positive `Int` without changing its identity, or a choice has no description, the recap query returns `FAILED_PRECONDITION`. The original entry remains available through the JWT history query.

[Canonical StoryPathManager contract](../contracts/STORYPATH_MANAGER_GRAPHQL_CONTRACT.md)

The service-local GraphQL SDL mirrors the canonical schema in
`microservices/contracts/storypath-manager.graphqls`.

## Verify

Name new Flyway SQL migrations `migration_<number>__<description>.sql`, using the next migration number.

Run `mvn verify` with Java 21 and Docker available. The integration tests use temporary RabbitMQ and MySQL containers and a local test signing key. They exercise event ingestion, deduplication, dead-lettering, JWT and ownership checks, concurrent writes, and paging while new events arrive.
