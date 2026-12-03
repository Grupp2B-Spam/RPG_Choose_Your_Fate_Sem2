# Story Path Manager

Story Path Manager is a Java 21 Spring Boot service. It records player choices from RabbitMQ in its own MySQL database and serves a character's history through authenticated GraphQL. RabbitMQ delivers individual choices, and consumers can request either the full history or the choices after their own saved checkpoint.

## Run locally

From this directory, set the issuer exactly as it appears in the access token. If the issuer uses `localhost` and your identity provider runs on the Docker host, also configure the JWKS address the container can reach.

```powershell
$env:STORYPATH_JWT_ISSUER = "http://localhost:8082/realms/choose-your-fate"
$env:STORYPATH_JWK_SET_URI = "http://host.docker.internal:8082/realms/choose-your-fate/protocol/openid-connect/certs"
docker compose up --build -d
```

The local services expose GraphQL on `http://localhost:8091/graphql`, RabbitMQ on port `5673`, the RabbitMQ management UI on port `15673`, and MySQL on port `3311`. Flyway initializes and updates the service's MySQL schema. The Compose file provides local-only password defaults and its port mappings bind to loopback. See [runtime configuration](src/main/resources/application.yml) for environment variables when running the Maven-built JAR with an existing broker or database. The service expects an RS256 access token with `typ=Bearer` and the configured audience, which defaults to `storypathmanager`.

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

## Verify

Run `mvn verify` with Java 21 and Docker available. The integration tests use temporary RabbitMQ and MySQL containers and a local test signing key. They exercise event ingestion, deduplication, dead-lettering, JWT and ownership checks, concurrent writes, and paging while new events arrive.
