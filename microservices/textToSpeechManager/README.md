# TextToSpeechManager

A separate Java 21 service for reusable speech. It implements RecapManager's GraphQL
wire contract, consumes narration work through request-based CloudEvent delivery,
stores audio in MinIO, and coordinates generation through its own MySQL metadata
vault. The whole application can scale to zero when deployed with Knative.

- [Architecture decisions and reasons](TEXT_TO_SPEECH_MANAGER_DECISIONS.md)
- [Serverless operation and cluster integration guide](SERVERLESS_GUIDE.md)
- [Metadata migrations](src/main/resources/db/migration)
- [GraphQL schema](src/main/resources/graphql/speech.graphqls) and [request contract](../recapManager/contracts/SPEECH_GRAPHQL_CONTRACT.md)
- [Live connection test setup and coverage](LIVE_CONNECTION_TESTS.md)
- [Tests ported from the old backend and their provenance](LEGACY_TEST_PORTS.md)
- [Architecture pattern review](../recapManager/ARCHITECTURE_PATTERN_REVIEW.md)

## Source structure

Java code under `src/main/java/dk/ek/gruppe2/ttsmanager` follows RecapManager's
responsibility-based package structure:

| Package | Responsibility |
| --- | --- |
| `config` | Spring bean configuration and the shared HTTP/GraphQL server lifecycle. |
| `controller` | Incoming GraphQL requests, HTTP event delivery and health endpoints. |
| `messaging` | RabbitMQ publication and the local queue consumer. |
| `model` | Speech identity and service-owned synthesis policy records. |
| `repository` | MySQL job persistence, leases and state transitions. |
| `security` | Authentication of internal callers and HTTP event senders. |
| `service` | Generation processing, get-or-create orchestration and queries. |
| `speech` | ElevenLabs and MinIO integration interfaces and implementations. |

The application entry point stays in the root package. The GraphQL SDL lives in
`src/main/resources/graphql`; no protobuf generation is needed. Tests retain `unit`, `integration`
and `connection` packages; the shared workflow fixture is under test-only `support`.

GraphQL HTTP parsing, operation selection, validation and response serialization
use Armeria's `armeria-graphql` module. `SpeechGraphQlController` authenticates
the JSON POST request before delegating to that transport. `SpeechMutationResolver`
applies the TTS-owned policy and calls `SpeechLookup`, returning a typed payload.
`SpeechGraphQlConfiguration` wires the SDL and maps resolver failures to safe
`BAD_USER_INPUT`/`UNAVAILABLE` errors. Blocking database, broker and wait operations
run on Armeria's blocking executor. GraphQL Java is aligned with Armeria's version
requirement rather than relying on Spring Boot's older managed default.

## Database migrations

Flyway applies versioned SQL from `src/main/resources/db/migration` before the
application uses the metadata vault. It records versions/checksums in
`flyway_schema_history`; later starts validate history and run only pending changes.
Existing pre-Flyway vaults are adopted at version 0, then V1 registers the existing
table without deleting speech jobs or changing their state. Empty vaults run V1
directly. The original `schema.sql` is retained unchanged as historical SQL and is
not executed by the application. Add V2 and later migrations for future changes;
do not edit an applied migration or seed Flyway's history table. Flyway clean is
disabled. The configured database must belong to TTS, not another service.

## Build and verify

From this directory:

```powershell
.\mvnw.cmd clean verify
docker build -t text-to-speech-manager:local .
```

Linux/macOS: `bash ./mvnw clean verify`. The Dockerfile builds the JAR from source
in a separate build stage with the project's pinned Maven wrapper; tests run
separately with `clean verify`. The runtime runs as a non-root user and supports Knative's `PORT`; the ordinary local
default is 9093. Docker requires a running Docker engine.

Tests are grouped into `unit`, `integration` and `connection`. `test` runs only
unit tests; ordinary `verify` also runs self-contained integration and connection tests. External provider/audio responses are
substituted; database integration uses H2 in MySQL compatibility mode. The network
tests start real local HTTP/GraphQL listeners. They do not prove connectivity to a
running RabbitMQ, MinIO, MySQL, identity provider or Kubernetes cluster.
Use the explicit `live-connections` profile for real service/dependency requests;
see the live guide above. Both ordinary and live tests mock paid providers.
The dedicated [connection workflow](../../.github/workflows/recap-tts-connections.yml)
starts real test infrastructure and both applications without paid-provider keys.

## Run locally

Follow [the local setup guide](LOCAL_SETUP.md) to run this service and RecapManager
together. This service's [Compose file](compose.yaml) runs the application, MinIO and the speech
metadata database. The application creates its missing bucket during local
startup. Speech synthesis uses ElevenLabs in every profile. RecapManager's Compose file
owns its vault; the root Compose file owns the shared RabbitMQ broker and includes
both service files. There is no separate local Compose stack.

With matching internal credentials configured, run
`docker compose up -d --build --wait rabbitmq text-to-speech-manager` from the
repository root. The application starts on port 9093 and uses Docker service DNS
for its stores and broker. Set `ELEVEN_LABS_API_KEY` before starting the service; see the guide for internal authentication and a RabbitMQ test message.
This runs the service in Docker Desktop; Knative is still needed for scale-to-zero.

The `local` profile uses the same real speech provider and internal credential and verified account ID
validation as deployment. See the [gateway identity contract](../recapManager/contracts/GATEWAY_IDENTITY_CONTRACT.md). Publishing and storage remain real. Default/production mode
uses external configuration and authenticated event delivery. Never enable the
local profiles in Knative. Supply runtime settings from repository secrets through
the deployment environment; they
are not baked into the image or required by the image build workflow.

## Public contracts

| Transport | Address | Authentication |
| --- | --- | --- |
| GraphQL | `POST /graphql`, mutation `getOrCreateSpeech` | `X-Gateway-Secret` plus verified `X-Account-Manager-Id` headers |
| HTTP event delivery | `POST /events/recap` | Separate `X-Event-Secret` credential |
| HTTP probes | `GET /health/live`, `GET /health/ready` | Unauthenticated; keep these internal |

There is no second REST speech API. GraphQL and event/probe HTTP requests share one port, supporting HTTP/1.1 and HTTP/2 behind a trusted Knative proxy.

The request contains only `text` and `waitMillis`. TextToSpeechManager selects
the voice/model/MP3 format from its own environment configuration and calculates
the audio hash. A cache hit returns `READY` with that hash and a newly signed MinIO URL. A miss publishes
durable work, waits within `waitMillis`, then returns `PENDING` or the completed
result. Generation failures eventually return `FAILED`; dependencies that cannot
accept work return GraphQL errors with `extensions.code=UNAVAILABLE`. Inspect `errors` even with HTTP 200.

RecapManager publishes `RecapGenerated` version 2 with the narrative and its
character/checkpoint/version metadata. It does not supply synthesis settings or an
audio hash. TextToSpeechManager's internal `SpeechRequested` version 2 references
a job hash; the job's settings are already stored in its metadata vault.
