# Choose Your Fate — minimal SceneIndexer and SceneManager

Two independent **Java 21 / Spring Boot 4.1.2** services, **MongoDB 7** and **RabbitMQ 4**.
This is a teaching/demo vertical slice based on the uploaded architecture description, not a production-ready game backend.

## Architecture and ownership

```text
StoryContentManager (not implemented; represented by seed_scenes.py)
    │ scene-content.updated {envelope + full scene payload}
    ▼
RabbitMQ: storycontent.events (topic exchange)
    │ scene-content.updated → scene-indexer.scene-changed queue
    ▼
SceneIndexer ────────── writes MongoDB.scenes (indexer readWrite user)
                                       │
                                       │ read only (manager DB user has read role)
                                       ▼
Player → GET/POST /scenes/* → SceneManager
                                       │
                                       │ player-choice.made {choice envelope}
                                       ▼
                               RabbitMQ: scenemanager.events
                                   /          \
        storypathmanager.player-choice     charactermanager.player-choice
                  (stub queue)                    (stub queue)
```

**CQRS division:** SceneIndexer is the only service writing the Mongo scene projection. SceneManager
never edits scene records and has a **MongoDB read-only credential**. Both run independently.

**Document alignment:** SceneIndexer consumes updates from StoryContentManager, owns MongoDB
scenes; SceneManager exposes `GET /scenes/{id}`, `GET /scenes/{id}/nextscenes`,
`POST /scenes/{id}/choices/{choiceId}`, and produces a message for StoryPathManager and
CharacterManager. Source: supplied *Choose Your Fate* report, section 2.2, pages 6–8.

## Run

Requires Docker with Compose and Python 3 (for the local event publisher). The Scenes
Compose file is included by the repository-root Compose file, so start the stack from
the repository root:

```bash
docker compose up --build -d rabbitmq mongo scene-indexer scene-manager
python3 microservices/Scenes/scripts/seed_scenes.py
```

To retrieve the character's current scene, [enable StoryPathManager's JWT query and bind the character to its owner](../storyPathManager/README.md#enable-the-jwt-history-query). Use the owner's access token and allow a moment for asynchronous indexing.

```bash
curl -i 'http://localhost:8084/scenes/start?characterId=char-123' \
  -H "Authorization: Bearer $ACCESS_TOKEN"
curl -i http://localhost:8084/scenes/start/nextscenes
```

When started through the repository-root `docker-compose.yml`, SceneManager is exposed on
`http://localhost:8084` to avoid colliding with the legacy backend on port 8080.

Submit a choice:

```bash
curl -i -X POST http://localhost:8084/scenes/start/choices/left \
  -H 'Content-Type: application/json' \
  -d '{"characterId":"char-123"}'
python3 microservices/Scenes/scripts/peek_events.py
```

The REST response is **202 Accepted**, and the same `player-choice.made` message appears in
both subscriber queues. Inspect queues, routing and dead-lettered messages in the
RabbitMQ UI at <http://localhost:15672> (`rabbitmq` / `rabbitmq`).

Run unit tests locally with Maven 3.9+ and Java 21:

```bash
mvn -f microservices/Scenes/scene-indexer/pom.xml test
mvn -f microservices/Scenes/scene-manager/pom.xml test
```

Reset demo data (destructive): `docker compose down -v`.

## HTTP shape

- `GET /scenes/{id}?characterId=char-123` with a bearer access token returns the destination of the character's latest recorded choice. A character with no recorded choices can read the starting scene (`SCENE_MANAGER_STARTING_SCENE_ID`, default `start`). A terminal choice has no destination.
- SceneManager reads the path up to three times, with 250 ms between reads when the destination does not match. If it still differs, the response is **403**. If a just-submitted choice takes longer to record, retry the scene GET. A missing or invalid token returns **401** and a failed StoryPathManager lookup returns **503**.
- `GET /scenes/start/nextscenes` → `[{"id":"mill","title":"Old Mill"}, ...]`.
- `POST /scenes/start/choices/left` with `{"characterId":"char-123"}` →
  `202 Accepted`, `{"eventId":"...","nextSceneId":"mill"}`.
- Missing/deleted scene → **404**. Choice not found in that scene → **400**.

## Event contracts (examples)

**StoryContentManager → SceneIndexer** through exchange `storycontent.events`, key `scene-content.updated`:

```json
{
  "eventId": "00000000-0000-4000-8000-000000000001",
  "eventType": "scene-content.updated",
  "occurredAt": "2026-11-27T12:00:00Z",
  "schemaVersion": 1,
  "payload": {
    "sceneId": "start",
    "sceneVersion": 1,
    "status": "PUBLISHED",
    "chapterId": "chapter-1",
    "name": "Crossroads",
    "description": "A path splits around an old tree.",
    "choices": [{
      "choiceId": "left",
      "label": "Go toward the mill",
      "beat": "You go toward the mill.",
      "destinationSceneId": "mill",
      "weight": 1,
      "grantedItemIds": []
    }]
  }
}
```

To retire a scene, publish the same envelope with `"status":"RETIRED"` and a newer
`sceneVersion`.
Indexer retains a tombstone (`deleted: true`) rather than physically deleting the document,
so a late version-1 upsert cannot resurrect it. SceneManager hides tombstones.

**SceneManager → subscribers** through exchange `scenemanager.events`, key `player-choice.made`:

```json
{
  "eventId": "generated-uuid",
  "eventType": "player-choice.made",
  "occurredAt": "2026-11-27T12:05:00Z",
  "schemaVersion": 1,
  "payload": {
    "characterId": "char-123",
    "sceneId": "start",
    "sceneVersion": 1,
    "choiceId": "left",
    "choiceLabel": "Go toward the mill",
    "beat": "You go toward the mill.",
    "destinationSceneId": "mill"
  }
}
```

The snapshot lets StoryPathManager store the original scene/choice text even after a scene
is edited. CharacterManager can use `effects`, subject to its own validation and transaction.

## Boundaries, assumptions and deliberately missing features

1. **Broker choice is an assumption.** The report says "Eventqueue" but does not specify
   RabbitMQ, topic names, exchange names, message schema or event versioning. Those are
   pragmatic additions in this sample, not requirements copied from the report.
2. **Choice submission checks are local.** A choice must exist in the requested scene.
3. **Ownership on choice submission is pending.** The POST endpoint accepts the supplied `characterId`.
4. **Downstream services are not implemented.** The two `demo.*` queues are stand-ins to
   visualize RabbitMQ fan-out. In production, StoryPathManager and CharacterManager should
   declare and consume their own durable queues and process `eventId` idempotently.
5. **Request retries are not yet idempotent.** A repeat HTTP POST creates a new `eventId`
   and may apply effects twice. Add a client request ID, durable deduplication and/or a
   transactional outbox before relying on this for real gameplay.
6. **Publisher confirmations/outbox/retries and API gateway/JWT integration are missing.**
   A broker failure may produce an error, and successful `send` alone does not prove a
   downstream service processed the event. An indexer poison message is dead-lettered to
   `scene-indexer.scene-changed.dlq` instead of retried indefinitely.
7. **Scene versioning is required from StoryContentManager.** The indexer uses a Mongo atomic
   version predicate and tombstones to protect against duplicate/out-of-order delivery.
   Events without a positive monotonic version are sent to the dead-letter queue.
8. **The `effects` JSON shape is only a placeholder contract.** Coordinate its final schema
   with CharacterManager. Likewise agree whether /nextscenes should reveal spoilers.
9. **Local credentials are for demonstrations only.** Replace them with secrets and remove
   exposed ports before deploying anywhere outside your development machine.

For the complete assignment, add an integration test with actual MongoDB and RabbitMQ
(e.g., Testcontainers), plus tests for stale upserts, deletes, unavailable broker,
authorization, and repeated POSTs.
