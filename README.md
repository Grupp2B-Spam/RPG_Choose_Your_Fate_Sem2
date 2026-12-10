# Choose Your Fate - Microservices

Choose Your Fate is a branching role-playing game built around eight backend microservices. Each service owns its business responsibilities and persistence. Services cooperate through HTTP, GraphQL and RabbitMQ; the browser uses an AccountManager session rather than managing access tokens itself.

## Architecture

| Area | Microservice | Responsibility | Storage |
| --- | --- | --- | --- |
| Identity | [AccountManager](microservices/accountManager/) | Keycloak login flow, browser sessions, game profiles and coordinated account/character deletion | MySQL account vault |
| Content | [StoryContentManager](microservices/storycontent-manager/) | Authoring chapters, scenes, choices, items, races, NPCs and quests; publishing definition changes | MySQL story content vault |
| Content | [SceneIndexer](microservices/Scenes/scene-indexer/) | Consuming scene-content events and maintaining the scene read model | MongoDB scene documents |
| Content | [SceneManager](microservices/Scenes/scene-manager/) | Serving projected scenes, checking navigation and publishing player choices | Reads the MongoDB projection |
| Player state | [CharacterManager](microservices/character-manager-service/) | Characters, inventory, equipment, quest state and local item/race projections | MySQL character vault |
| Player state | [StoryPathManager](microservices/storyPathManager/) | Recording ordered choice histories and exposing incremental journey queries | MySQL journey vault |
| Generated media | [RecapManager](microservices/recapManager/) | Combining new journey choices with saved narratives and requesting optional narration | MySQL recap vault |
| Generated media | [TextToSpeechManager](microservices/textToSpeechManager/) | Generating and reusing narration with TTS-owned synthesis settings | MySQL job metadata and MinIO audio objects |

[Keycloak](microservices/auth/) provides authentication and signs access tokens. [RabbitMQ](microservices/contracts/README.md) carries events. The [NGINX gateway](microservices/gateway/README.md) verifies browser sessions through AccountManager and routes protected API requests. The [frontend](choose-your-fate-frontend/) provides the player interface.

The current architecture and vault diagrams are in [final-diagrams/](final-diagrams/).

## How the services cooperate

### Login and authorization

1. AccountManager redirects the browser to Keycloak using OpenID Connect Authorization Code flow with PKCE.
2. AccountManager handles the callback and keeps tokens on the server. The browser receives an `ACCOUNT_SESSION` cookie and returns to the account page.
3. For protected gameplay requests, the gateway checks the session with AccountManager and forwards the server-held access token as `Authorization: Bearer ...`.
4. Protected resource services validate tokens against the configured Keycloak issuer, public signing keys and permissions. Character ownership uses the verified Keycloak subject rather than a browser-supplied account ID.

Account/login routes are proxied to AccountManager. Gameplay requests pass through the gateway. Bearer tokens are not included in RabbitMQ messages. Authentication, ownership checks and the account-deletion service-account permissions are described in the [AccountManager guide](microservices/accountManager/README.md) and [security contract](microservices/recapManager/contracts/GATEWAY_IDENTITY_CONTRACT.md).

### Authored content and player choices

- StoryContentManager publishes complete scene snapshots and item/race definitions through `storycontent.events`.
- SceneIndexer consumes `scene-content.updated` from `scene-indexer.scene-changed` and updates MongoDB. SceneManager reads this projection instead of querying the authoring vault.
- CharacterManager consumes item/race definitions into local projections.
- SceneManager publishes `player-choice.made` through `scenemanager.events`. CharacterManager updates character progression, while StoryPathManager records the journey in its own queue consumer.
- SceneManager queries StoryPathManager over GraphQL to check the latest recorded progression. StoryPathManager checks ownership through CharacterManager's HTTP API.

This separates content writes from scene reads. Cross-vault IDs identify related entities, but services do not use cross-database joins or foreign keys.

### Recaps and audio

RecapManager queries StoryPathManager over GraphQL for choices after its saved checkpoint. New choices are combined with the existing narrative; the updated narrative and checkpoint are committed together. An unchanged journey returns the saved narrative without another model call.

For supported summary updates, RecapManager stores a publication intent in its transactional outbox and publishes `RecapGenerated` to RabbitMQ. TTS consumes that work and stores audio in MinIO. RecapManager can also call TTS's GraphQL `getOrCreateSpeech` mutation to retrieve cached audio or request missing work, waiting within a bounded timeout.

TTS calculates its cache identity from the text and its own voice/model/output settings. Its metadata vault coordinates jobs and retries. GraphQL returns audio status, a content hash and a signed download URL; RecapManager does not store audio bytes. Normal local operation uses the configured Ollama and ElevenLabs integrations; provider mocks belong to the test suites.

## Run locally with Docker Compose

### Prerequisites

- Docker Desktop or Docker Engine with a running Linux-container engine.
- Docker Compose v2 with support for `include` (2.20 or newer).
- Available memory for several databases and Java services. Startup is staged to reduce simultaneous initialization, but this does not reduce the final running footprint.
- An accessible Ollama endpoint/model for recap generation and an ElevenLabs API key for real narration.

The application Dockerfiles build their JARs inside Docker. A local Maven installation, JDK and prebuilt `target` directories are not required for Compose startup. The frontend is also built inside its image. The local MinIO dependency is built from official Community source through the TTS-owned Dockerfile.

### Configuration

Create or update the gitignored `.env` in the repository root before starting Compose. Keep existing private values; do not overwrite an existing file blindly. The full service-by-service inventory is [MICROSERVICE_VARIABLES_AND_SECRETS.md](MICROSERVICE_VARIABLES_AND_SECRETS.md).

The main settings for the default local browser origin are:

| Setting | Purpose / local value |
| --- | --- |
| `ACCOUNT_OIDC_CLIENT_SECRET` | Private secret shared by AccountManager and its imported Keycloak client. Generate once for a fresh realm; use the existing client secret for an existing realm. |
| `ACCOUNT_GATEWAY_SECRET` | Separate private credential shared by the gateway and AccountManager's session-check endpoint. |
| `ACCOUNT_WEB_ORIGIN` | `http://localhost:5173` for the frontend entry point below. |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8082/realms/choose-your-fate` for the default Compose realm. Must match token `iss`. |
| `KEYCLOAK_JWK_SET_URI` | `http://keycloak:8080/realms/choose-your-fate/protocol/openid-connect/certs`, reachable from the containers. |
| `KEYCLOAK_AUDIENCE` | `choose-your-fate-api`, matching the realm's API audience configuration. |
| `AI_OLLAMA_BASE_URL` | Endpoint reachable from RecapManager; the Compose default uses `http://host.docker.internal:11434`. |
| `AI_OLLAMA_CHAT_MODEL` | Model available at that Ollama endpoint. |
| `ELEVEN_LABS_API_KEY` | Private provider key required by TTS for normal narration generation. |

The Keycloak issuer is browser-facing, while the JWKS address is container-facing; they need not have the same hostname. Database, RabbitMQ and MinIO settings have local defaults in their owning Compose files. Configure overrides consistently on both sides of each connection. Credentials stored in existing data volumes are not changed just by editing `.env`.

For Keycloak admin-console access, set `KC_BOOTSTRAP_ADMIN_USERNAME` and `KC_BOOTSTRAP_ADMIN_PASSWORD` before initializing a fresh Keycloak volume. GitHub sign-in additionally needs its broker configuration. See [AccountManager setup](microservices/accountManager/README.md#run-locally) for realm/client details and existing-realm upgrades. Realm import does not overwrite an already imported realm.

### Build and start

Run from the repository root:

```shell
docker compose --profile prod config --quiet
docker compose --profile prod up --build -d
```

Open [http://localhost:5173](http://localhost:5173), sign in through Keycloak and use the account page to load or create characters. Available content and local initialization data are owned by the relevant services.

The `prod` **Compose profile** enables the profiled application containers, frontend and gateway. It is not a Spring profile or a production-hardening mode. Plain `docker compose up -d` starts the unprofiled services and stores but does not enable every application.

Root [docker-compose.yml](docker-compose.yml) includes each service's own Compose file. [docker-compose.override.yml](docker-compose.override.yml) adds health-based startup stages automatically. Include order alone does not determine startup order. See [COMPOSE_STARTUP.md](COMPOSE_STARTUP.md) for staging and limited-memory development.

The gateway is also exposed on `http://localhost:8083`. If using it as the browser entry point, set `ACCOUNT_WEB_ORIGIN=http://localhost:8083` and ensure Keycloak allows that callback. Keep the chosen origin consistent throughout login and gameplay.

### Local addresses

These are host-side ports from the Compose files; containers use service DNS names and internal ports.

| Component | Host address |
| --- | --- |
| Frontend | `http://localhost:5173` |
| Gateway | `http://localhost:8083` |
| Keycloak | `http://localhost:8082` |
| AccountManager | `http://localhost:8092` |
| StoryContentManager | `http://localhost:8081` |
| CharacterManager | `http://localhost:8010` |
| StoryPathManager GraphQL | `http://localhost:8091/graphql` |
| RecapManager | `http://localhost:8090` |
| SceneManager | `http://localhost:8084` |
| TTS GraphQL | `http://localhost:9093/graphql` |
| RabbitMQ / management UI | `localhost:5672` / `http://localhost:15672` |
| MinIO object API / console | `http://localhost:9002` / `http://localhost:9003` |

Direct service ports are useful for development and API tools. The browser flow uses session cookies and proxies; direct protected API calls require the appropriate bearer token. Versioned HTTP endpoints use `X-API-VERSION` according to their endpoint contract.

### Inspect and stop

```shell
docker compose --profile prod ps -a
docker compose --profile prod logs --tail 100 recap-manager text-to-speech-manager
docker stats --no-stream
docker compose --profile prod down
```

`down` preserves named volumes. For a deliberate reset of this Compose project's data, use:

```shell
docker compose --profile prod down --volumes
```

This removes Compose-managed volumes, including local realm/users, database records and audio objects. It does not remove external volumes. Rebuilds alone do not reset persisted data.

## Contracts and testing

Published RabbitMQ event specifications and the canonical StoryPath GraphQL schema are in [microservices/contracts/](microservices/contracts/). Recap's [connection contracts](microservices/recapManager/contracts/) describe journey retrieval, speech and authentication. The TTS provider schema is [speech.graphqls](microservices/textToSpeechManager/src/main/resources/graphql/speech.graphqls). REST documentation is generated through OpenAPI/Swagger where configured; transport schemas are supplemented by behaviour and security documentation.

Run checks from the owning Java service directory, for example:

```powershell
cd microservices/recapManager
.\mvnw.cmd test
.\mvnw.cmd verify
```

Use `bash ./mvnw` on Linux/macOS. IDE/local Maven runs require the JDK version declared in the service's `pom.xml`.

RecapManager and TTS separate `unit`, `integration`, `connection` and `connection/live` test packages. Their ordinary `verify` runs self-contained integration/contract checks. Other services have different naming conventions; StoryContentManager and StoryPathManager include tests that start real MySQL/RabbitMQ through Testcontainers and therefore require Docker.

The explicit `live-connections` profile in Recap/TTS exercises actual service and infrastructure connections. Ollama and ElevenLabs are mocked in these tests to avoid provider quota. Read the [Recap connection guide](microservices/recapManager/LIVE_CONNECTION_TESTS.md) and [TTS connection guide](microservices/textToSpeechManager/LIVE_CONNECTION_TESTS.md) before running against dedicated test stores.

The [Recap/TTS connection workflow](.github/workflows/recap-tts-connections.yml) starts disposable infrastructure and runs selected live scenarios. Service-specific workflows build and test independently; the [shared image-publishing workflow](.github/workflows/publish-image.yml) handles microservice releases.

## Kubernetes and monitoring

The Kubernetes setup is separate from Compose. Follow [kubernetes/README.md](kubernetes/README.md) for prerequisites, configuration, deployment and verification:

```powershell
.\kubernetes\scripts\setup.ps1
.\kubernetes\scripts\deploy.ps1
```

The configured frontend entry point is `http://app.localhost`. The manifests currently use KEDA to scale SceneManager and CharacterManager by request rate, and TTS by RabbitMQ queue depth. TTS currently has a minimum of one replica; this checkout does not provide HTTP activation or scale-to-zero for it.

[monitoring/](monitoring/) contains the separate Grafana/Loki/Alloy Compose stack. Its dashboards and log collection complement the cluster's Prometheus metrics; they are not required to start the application with Compose.

## Legacy

The old monolithic backend has been moved to [legacy/](legacy/).
