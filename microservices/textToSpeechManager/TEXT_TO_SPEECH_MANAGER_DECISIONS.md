# TextToSpeechManager architecture decisions

## 2026 12 02 Avoid adding patterns without a concrete need

Status: clarified by the user. Retain TTS's existing content identity, generation
leases, reusable objects and independent jobs. The pattern review does not justify
a new saga, CQRS split or tombstone mechanism for the current TTS contract. Future
patterns need a specific business requirement; they are not a checklist. See the
[implementation recommendations](../recapManager/ARCHITECTURE_PATTERN_REVIEW.md).

## 2026 12 02 SceneManager connection clarification

Status: clarified by the user. SceneManager has no TTS integration. Remove the
earlier interpretation that a SceneManager-to-TTS sender is planned or missing;
it is not a connection to implement or test in this service's scope.

## 2026 12 02 Preserve relevant monolith regression scenarios

Status: requested by the user. Port the old backend's applicable TTS tests with
their source revisions and TTSP IDs recorded in [the port map](LEGACY_TEST_PORTS.md).
Use the current text policy, content-addressed audio and durable job flow; do not
restore character lookups, database blobs or paid provider calls. Keep validation
in unit tests and persistence/reuse scenarios in integration tests. Replace
overlapping microservice assertions instead of adding duplicate tests. The old
cached-audio-without-summary case is incompatible with the current text contract.

## 2026 12 02 Explicit live connection verification

Status: accepted by the user. Add `live-connections` tests against actual TTS,
RabbitMQ, MySQL, MinIO and identity infrastructure. Unique text ensures speech work
is exercised; verify queue completion before a gRPC fallback could mask failure.
Also verify authenticated HTTP event delivery and completed duplicate reuse.
Missing settings/services fail rather than skip. Ordinary verification stays
self-contained. Both Ollama and ElevenLabs must remain mocked in tests, including
live suites. The real TTS process uses a forced loopback provider URL and dummy
key, with an isolated queue/exchange to prevent other consumers using quota.
See [the live guide](LIVE_CONNECTION_TESTS.md)
and [pattern recommendations](../recapManager/ARCHITECTURE_PATTERN_REVIEW.md).

## 2026 12 02 Disposable CI dependencies

Status: accepted by the user. Actions starts real infrastructure and test-owned
Recap/TTS applications automatically. Its Keycloak realm/clients are disposable
test fixtures, not a change to AccountManager's login setup. Generate masked
credentials and real service-account tokens per run; no production or paid-provider
secrets are required. StoryPath is not launched until its owning team implements it.

This log records TextToSpeechManager decisions, their reasons and consequences.
Add a dated entry when a decision is accepted, changed or superseded. Proposals
remain explicitly marked until agreed. Dates use Europe/Copenhagen time.
RecapManager's own decisions are recorded separately in
[RECAP_MANAGER_DECISIONS.md](../recapManager/RECAP_MANAGER_DECISIONS.md).

## 2026 11 27 TextToSpeechManager boundary

Status: accepted. TextToSpeechManager is a separate microservice under
`microservices/`, independent of the monolithic backend. It owns speech generation
and reusable audio. RecapManager continues to own narratives and their checkpoints.
This keeps the two services independently deployable and avoids retrieving
narratives from the old backend.

## 2026 11 27 Speech integration contracts

Status: accepted, preserving the existing implementation. RabbitMQ is the primary
generation trigger. The existing `choose_your_fate.speech.v1.SpeechService`
`GetOrCreateSpeech` RPC retrieves cached speech or requests missing speech. It waits
within the requested bound, then returns `PENDING` if generation is unfinished.
`READY` includes an audio URL. The wire contract remains compatible with RecapManager.

Audio identity includes the exact text, voice, model and output format using the
existing length-prefixed SHA-256 algorithm. A narrative change therefore creates a
new identity, while repeated requests for the same version reuse its audio.

## 2026 11 27 Service authentication

Status: accepted, carrying forward the existing service rule. HTTP and gRPC business
requests validate caller JWTs. Queue events do not contain user JWTs; RabbitMQ
credentials and network access define the queue trust boundary. JWT issuer,
audience and keys are deployment configuration, not invented service constants.

## 2026 11 27 Serverless deployment scope

Status: accepted. Prepare the service to run in a Kubernetes cluster with the
existing NGINX ingress controller. Do not create Kubernetes, ingress or autoscaler
manifests in this change. Explain activation, persistence, protocols, configuration
and operational limitations in a guide separate from this decision log.

## 2026 11 27 Outgoing dependency substitutes

Status: accepted, carrying forward the existing development rule. Tests and local
development can substitute external data and provider responses. Production
publishing uses actual RabbitMQ. No other team's microservice is created as part
of TextToSpeechManager.

## 2026 11 27 Whole application scales to zero with Knative

Status: accepted by the user. Use Knative to scale the entire TextToSpeechManager
application to zero, retaining the existing gRPC protocol. The alternative of an
always-running gRPC API with KEDA-scaled generation workers was considered and not
selected. Idle application instances can stop; RabbitMQ, the event-delivery
infrastructure, MinIO, MySQL and the Knative activation infrastructure remain
available. Cold starts can cause an initial lookup to time out and be reported by
RecapManager as pending.

Implementation: serve gRPC, authenticated CloudEvent delivery and health checks on
one HTTP/2-capable port, honoring Knative's `PORT`. Armeria supplies this shared
listener while Spring Boot supplies dependency injection and configuration. There
is no scheduled worker or permanent RabbitMQ consumer in the default profile.
Generation completes inside an event request before that request succeeds.

## 2026 11 27 Local dependency ownership

Status: accepted by the user. Define every local dependency in its owning
microservice's existing Compose file. TextToSpeechManager owns MinIO, its metadata
MySQL vault. Local bucket initialization and the audio fixture are handled by
the application itself, as recorded below. RecapManager keeps its own
vault; RabbitMQ remains shared infrastructure in the root Compose file. The root
includes the service files to provide one network. Do not create a separate local
Compose stack or duplicate another service's database or the shared broker.

Start the service-owned dependencies with ordinary `docker compose up -d`; do not
require a separate Compose profile. This replaces the initial profile restriction,
which caused normal startup to skip the entire speech dependency setup. Keep
application development defaults restricted to Spring's local profile.
The initial local identity simulation recorded here was superseded on 2026-12-02
by Keycloak-authenticated gateway context. The playable MP3 fixture, real storage
and publishing remain. Production keeps its configured
identity provider and provider credentials. See LOCAL_SETUP.md for the runnable
commands. Deployment configuration is supplied privately through the environment.

## 2026 11 27 MinIO audio and separate MySQL metadata vault

Status: accepted by the user. Keep audio files in MinIO as shown in the Patrick
diagram and add a service-owned MySQL metadata vault. Store content identities,
generation state, attempt counts and worker leases in MySQL; do not store audio
bytes in the database. Atomic conditional row updates coordinate concurrent
instances more simply than object-only metadata. The cost is a database that
needs credentials, backups and connection capacity even when the application is
scaled to zero. Only `architecture-chooseYourFate-revision-level-2.drawio`, the
working duplicate, is updated to show the separate stores. Keep the original
Patrick revision unchanged as a reference; future diagram edits target the
working duplicate unless explicitly requested otherwise.

The audio upload and metadata commit are separate operations. Retrying a job
checks its deterministic MinIO object key before calling ElevenLabs, recovering
an upload that succeeded before the instance stopped. Expired leases can be
reclaimed, and lease tokens prevent an older worker from completing a newer
worker's metadata. This provides reusable results and bounded retries, not an
exactly-once guarantee for billed provider calls.

## 2026 11 27 Event delivery and local development

Status: implementation decision within the accepted serverless design. A
RabbitMQ-to-HTTP delivery component must retain work until the sink succeeds,
perform bounded retries and dead-letter failed deliveries. Its HTTP request uses
its own verified JWT with an explicitly allowed subject. User JWTs are never
stored in or read from queue messages. A stock event source must not be assumed
to support authenticated delivery without verifying its capabilities; this is a
cluster integration prerequisite.

The `local` profile provides a direct RabbitMQ consumer for development without
Knative and uses an explicit MP3 fixture in mock provider mode. This profile must
not be used in Knative, because an in-process queue subscription cannot activate a
container that has scaled to zero. Default production synthesis uses ElevenLabs.

## 2026 11 27 TTS owns synthesis configuration and audio identity

Status: accepted by the user. Voice, model and output format are configured only
by TextToSpeechManager using SPEECH_VOICE_ID, SPEECH_MODEL and
SPEECH_OUTPUT_FORMAT. HTTP callers of RecapManager and gRPC callers of this service
do not choose these settings. The gRPC request carries text and the bounded wait;
this service constructs the synthesis specification and computes its audio hash.
The response includes that hash, status and a fresh URL when ready.

RecapGenerated version 2 contains text and recap metadata. Its default routing key
is recap.generated.v2. Older queued version 1 recap payloads are read as text only;
their synthesis options and hash do not override this service's configuration.
Both the event and gRPC paths use the same configured specification, so duplicate
requests reuse the same audio. Changing text or any synthesis setting produces a
new identity without changing the hash algorithm or invalidating old audio files.

Internal SpeechRequested version 2 contains a job hash only. The specification is
persisted before publication and loaded from MySQL for processing, including for
older queued internal events. Thus queued jobs retain their original settings
across configuration changes. No new database schema or data migration is needed.
The existing leases, retries, provider adapter and object storage flow are reused.

## 2026 11 27 Application-owned local initialization

Status: accepted by the user. Remove the separate tts-local-bootstrap container
and its Python/FFmpeg setup. The local application creates the configured MinIO
bucket if missing before exposing its endpoints or consuming messages. It leaves
existing buckets, audio and access policies unchanged. Concurrent creation of an
already-owned bucket is safe; connection or permission failures fail startup.

The mock provider reads a bundled synthetic one-second 440 Hz MP3 fixture instead
of requiring a generated file on disk. Custom TTS_MOCK_AUDIO_FILE values still
support plain file paths, file URIs and classpath resources. Neither FFmpeg nor
Python is required by application startup. The fixture was generated using
FFmpeg's sine source at 44100 Hz and encoded with libmp3lame at 128 kbps.

Only Spring's local profile creates the bucket. Production/Knative continues to
use pre-provisioned private storage and restricted credentials, avoiding bucket
administration permissions and provisioning work during serverless cold starts.

## 2026 11 27 Local application container in the owning Compose file

Status: accepted by the user. Run TextToSpeechManager in Docker Desktop through
its existing Compose file, included by the root. Start the application by default
without a special Compose profile. Keep the speech stores in that same file and
reuse the root's shared RabbitMQ. The application waits for its MySQL and MinIO
health checks, uses internal Docker DNS, and signs URLs against the configured
browser-reachable MinIO origin. Expose its HTTP/gRPC port on localhost:9093.

The Compose application uses the local Spring profile with mock provider audio
by default. Its local RabbitMQ topology declaration includes the matching
publisher-owned exchange contract, so manual queue tests do not depend on a
running RecapManager. Production still uses external event-delivery topology.
Mount only the local public JWT verification key read-only. Runtime settings are
injected as environment values; no credentials or private keys enter the image.

Build the application and generated protobuf sources inside a separate Docker
build stage using the project's pinned Maven wrapper. This removes the host-JAR
prerequisite. The runtime image keeps its Java 21 non-root execution and accepts
Knative's PORT without forcing a local profile. Tests remain a separate verify
step. No Docker Hub publication or Kubernetes manifests are introduced here.

Docker Desktop demonstrates local processing and service integration, not
Knative activation or scale-to-zero. That behavior requires the cluster
prerequisites in SERVERLESS_GUIDE.md; an ordinary Compose restart policy is not a
replacement for the serverless activation infrastructure.

## 2026 11 27 Shared local broker credentials

Status: requested by the user. Use rabbitmq/rabbitmq as the no-environment local
broker account across the root broker, this service, RecapManager and the included
StoryContentManager client. Prefer RABBITMQ_USERNAME and support RABBITMQ_USER as
a lower-priority alias everywhere. Leave production's required runtime credentials
and other service-owned database/storage accounts unchanged; their client and
server defaults already match. Document the full local credential table.

Persisted RabbitMQ users do not change when Compose defaults change. Repair an
existing local account with rabbitmqctl rather than clearing its volume. Do not
overwrite actual environment files or reset queues as part of this config change.

## 2026 11 27 Local gRPC connection without shell setup

Status: requested by the user. RecapManager's local profile contains its own speech
client settings and connects to this service on the published localhost:9093
port. Running the two services locally must not depend on manually injecting
three SPEECH_* connection variables. This service's Docker port mapping and
HTTP/2 cleartext listener already provide the receiving side of that connection.

## 2026 12 02 Keycloak-authenticated gateway identity

Status: accepted by the user. TTS independently verifies Keycloak RS256 service
access tokens, their issuer, audience, expiry and exact trusted gateway subject.
Accept account ID and USER/ADMIN permissions only from that authenticated context,
including when RecapManager forwards it over gRPC. Browser login, registration,
sessions and user tokens remain with AccountManager and the gateway. Do not infer
player permissions from the service account's own realm/client roles.

Remove local PEM verification, key mounts and the offline role claim path. All
profiles share Keycloak trust; local data/audio fixtures and RabbitMQ consumption
remain. Public issuer/backchannel configuration follows AccountManager's naming
and addresses. No client secret is needed by TTS. The gateway/identity team must
provide a dedicated service identity, audience, sender implementation and verified
permission source; those are not created in another team's service. Document the
shared receiving contract in
[GATEWAY_IDENTITY_CONTRACT.md](../recapManager/contracts/GATEWAY_IDENTITY_CONTRACT.md).
The Knative HTTP event endpoint keeps its separate delivery identity allowlist;
local AMQP messages continue without JWTs. Empty sender allowlists deny requests.

## 2026 12 02 Remove runtime mocks and generated fixtures

Status: accepted by the user. This supersedes all earlier decisions permitting
runtime retrieval, ownership, language-model or audio fixtures. Keep substitutes
inside automated tests only. Remove mock settings, fixture resources and runtime
branches rather than merely changing their defaults. The local profile configures
real local infrastructure; it no longer supplies application data or fake results.

RecapManager uses real StoryPath and speech gRPC clients and its configured AI
model. TextToSpeechManager uses ElevenLabs in every profile and requires its API
key; real synthesis consumes provider quota. Remove the synthetic MP3 and local
fixture model. Dependency failures must not produce substituted success results.
Character ownership cannot be inferred by comparing new AccountManager IDs to
legacy CharacterManager IDs. Until the provider's compatible contract is available,
USER ownership checks fail closed. Existing ADMIN authorization remains unchanged.
Previously saved summaries/audio are not deleted by this code change.

## 2026 12 02 Minimal character identity comes from StoryPath

Status: accepted by the user. This replaces the earlier assumption that an
ownership-specific CharacterManager client or separate ownership feed is needed.
StoryPathManager already supplies RecapManager's journey data; extend that response
with the owning AccountManager `account_id` alongside `character_id`. Require both
on every page, including empty histories, with a consistent owner across pages.

RecapManager validates the authenticated account against that response before
returning an existing narrative or generating a new one, then retains just the
character/account association locally. Do not fetch character profiles, recreate
another service's account logic, seed identities or infer ownership from overlapping
numeric IDs. A local association is not a substitute for the next fresh StoryPath
response. ADMIN retains its existing bypass. No extra ownership transport is added.
TTS remains independent of character profiles: text and its own synthesis settings
are sufficient. It checks caller context without copying the character association.

## 2026 12 02 Own the TTS connection-test lifecycle

Keep TTS's process launcher and provider mock under its own standard `src/test/java`
tree. Other projects must not import these helpers or add TTS source directories
to their Maven builds. The TTS-owned `SpeechTestHost` can start the real TTS JAR
with the forced ElevenLabs mock for independently running consumer tests.
It exports only endpoint, broker and expected-response settings. GitHub Actions
starts and stops this host outside RecapManager's Maven invocation.

## 2026 12 03 Follow the updated AccountManager session contract

Status: accepted by the user. Supersedes the earlier service-JWT and USER/ADMIN
header contract. AccountManager owns Keycloak tokens and browser sessions; the
gateway validates the session and forwards `X-Account-Manager-Id`. These services
authenticate its internal connection with a separately provisioned
`INTERNAL_GATEWAY_SECRET` in `X-Gateway-Secret`. Recap forwards those two values
over gRPC. No ADMIN permission/bypass is inferred; ownership is required.

Remove direct Keycloak/JWKS configuration, JWT-specific code/dependencies and
obsolete token tests. Empty configured credentials deny access. Local Compose
and local profiles agree on explicit development defaults. Deployment secrets
must differ from AccountManager's OIDC and session-check credentials.

TTS HTTP CloudEvent delivery uses a separate `TTS_EVENT_SECRET` in `X-Event-Secret`.
RabbitMQ messages and broker authentication are unchanged. The delivery platform
must inject the header; it is not placed inside queued payloads. CI now generates
temporary internal credentials and needs no Keycloak instance for these tests.
Paid providers stay mocked. No AccountManager, gateway or frontend code is changed;
the gateway team must implement the gameplay sender using this agreed receiver contract.

Clean-build verification also exposed a protobuf dependency-extraction failure with
separate temporary directories for the Java and gRPC goals. Both goals now use
the shared extraction path, matching RecapManager's working build configuration.

## 2026 12 03 Allow bounded database startup retries locally

The local TTS log shows a MySQL handshake timeout before schema initialization can
obtain a connection. Local execution now gives Hikari a 60-second initialization
retry budget, a 30-second connection acquisition timeout, a 10-second driver
connection timeout and a 30-second socket timeout. This accommodates slow local
startup on the shared 8 GB development machine without disabling database
initialization or ignoring connection errors. Driver calls can extend the retry
budget; this is not a strict overall startup deadline. Deployment defaults remain
unchanged. Persistent failures still require the metadata vault's logs; this
exception alone does not establish an out-of-memory failure.

## 2026 12 03 Java containers require the Compose prod profile

At the user's request, Java application containers use the Compose prod profile.
A normal docker compose up -d starts infrastructure; docker compose --profile prod up -d
includes application containers. This is a Compose startup selection and does not
change the application's Spring profile. Explicitly targeting a service can also
start it without enabling the profile.

## 2026 12 03 Match RecapManager's package organization

Group TTS application code by responsibility using config, controller, messaging,
model, repository, security, service and speech packages. Keep only the Spring Boot
entry point at the root so component scanning continues to cover all packages.
Move the shared workflow fixture into a test-only support package and update
imports in existing tests. Preserve class names, business logic, wire contracts,
configuration keys and the existing unit/integration/connection test grouping.

## 2026 12 03 Track metadata schema changes with Flyway

Match RecapManager's migration approach: add Boot's Flyway starter and MySQL module,
disable basic Spring SQL initialization, and version SQL under db/migration. V1
preserves the historical speech_job definition; schema.sql remains unchanged and
is no longer run at application startup. Future changes require new migrations.
Flyway records versions/checksums, validates applied migrations and runs pending
changes before JDBC-dependent application beans start. Clean is disabled.

Non-empty pre-Flyway TTS vaults baseline at version 0 before applying the idempotent
V1; existing jobs, attempts, leases and cached audio identities remain intact.
Empty vaults apply V1 directly. The configured target must be TTS's own database.
MinIO objects and synthesis behavior do not change. No extra credentials are needed.

Ordinary database-backed fixtures now use Flyway. Integration tests cover fresh
creation, adoption preserving a READY job, checksum validation and a second startup
with no pending changes. The existing live MySQL suite also checks recorded V1
history after starting the real TTS process. Remove its obsolete requirement for
LIVE_TEST_GATEWAY_TOKEN; authentication already uses INTERNAL_GATEWAY_SECRET and
the verified account ID. Provider mocks remain confined to tests.



## 2026-12-04 GraphQL replaces internal gRPC connections

Status: accepted at the user's request; supersedes earlier gRPC transport decisions.
RecapManager reads StoryPath journey pages through a GraphQL query and calls TTS
through the `getOrCreateSpeech` mutation over HTTP. TTS retains its single Knative
port and event endpoint. Runtime protobuf generation and gRPC dependencies are
removed from these two services; each keeps its own Java types. StoryPath remains
a proposed provider contract, not an implementation created by RecapManager.

Incremental snapshots, ownership checks, atomic narrative/checkpoint updates,
TTS settings/cache identity, bounded waiting and RabbitMQ event contracts stay
unchanged. Internal authentication uses the existing HTTP credential/account
headers. Error or partial GraphQL data fails closed, including HTTP 200 responses.
URLs include `/graphql`; HTTPS is the default, with local/Compose HTTP settings.
Connection tests and the CI application-to-application scenario now use GraphQL;
paid providers remain test-only mocks. Both services must be deployed together.


## 2026-12-04 Keycloak resource-server authentication

Status: accepted; supersedes the shared internal credential/identity-header setup.
Mirror StoryContentManager's Nimbus JWT validation: configured JWKS, issuer,
expiry/not-before, audience and realm/client role conversion. AccountManager owns
login/registration and the gateway forwards its access token. Recap forwards that
verified token unchanged over GraphQL; TTS validates it independently. USER or ADMIN
is required; Recap ownership still has no ADMIN bypass. Swagger/probes remain public.
RabbitMQ messages and the separate HTTP event-delivery credential stay unchanged.

The supplied settings stay in ignored root .env, with explicit Compose and IDE
network addresses. No PEM keys, runtime mocks or shared-secret player fallback.
Tests use ephemeral signing keys/public JWKS, never production keys or paid providers.

Ownership now uses the verified Keycloak sub, matching the current system setup.
StoryPath's consumer contract returns ownerSubject rather than an AccountManager ID.
Recap migration V5 retires numeric ownership associations; fresh authorized StoryPath
responses repopulate subjects. Existing narratives/checkpoints/outbox are preserved.
No custom account-ID claim, numeric identity mapping or header fallback is needed.


## 2026-12-04 Local memory-limit experiment

At the user's request, trial a 448 MiB TTS metadata-vault limit between the
384 MiB setting that failed and the 512 MiB setting confirmed to start successfully.
Account and Character vaults use the same trial midpoint. Keep the 64 MiB InnoDB
buffer pool and other service limits. Every Compose service, including optional
monitoring, now has an explicit memory cap. These are maximums, not reservations;
448 MiB still needs runtime verification and may require restoring 512 MiB.

Follow-up: Account vault exited with code 137 at 448 MiB. Restore that vault
to the previously working 512 MiB setting; Character and TTS vaults retain their
448 MiB trial limits until their own runtime results justify a change.

## 2026-12-06 Use Armeria's GraphQL transport and separate resolver wiring

Replace the controller's handwritten GraphQL HTTP parsing/serialization with the
existing server framework's `armeria-graphql` module. Retain the controller as the
JSON POST authentication boundary, extract the mutation into `SpeechMutationResolver`,
and put schema wiring and error mapping in `SpeechGraphQlConfiguration`. Return a
typed payload instead of a field-name map. Keep GraphQL Java at the version required
by Armeria 1.42.0 (26.0), overriding Boot's older managed version to avoid incompatible
runtime APIs. Use the blocking executor because the existing workflow performs JDBC,
RabbitMQ confirmations and bounded polling.

Keep the SDL, endpoint, arguments, state values, empty URL for non-ready results,
TTS-owned voice/model configuration, cache identity, retries, RabbitMQ/CloudEvent
processing, Keycloak validation, timeouts and MinIO ownership. `getOrCreateSpeech`
remains a mutation because a miss can create work. A separate Spring web stack,
subscriptions, pagination and DataLoader are unnecessary for this one-field workflow.

Retain all existing tests and add network regression cases for selected operations,
aliases/fragments, variable validation, malformed bodies, bounded pending results,
terminal failed jobs and sanitized dependency errors. Paid providers stay mocked.
Full broker/MySQL/MinIO live tests still need their existing CI infrastructure.

References: [Armeria GraphQL service](https://armeria.dev/docs/server/graphql/)
and [GraphQL over HTTP guidance](https://graphql.org/learn/serving-over-http/).

## 2026-12-06 Adapt GraphQL cleanup to the main-based branch

The GraphQL cleanup was moved to a branch based directly on main. This base uses
the shared internal secret and verified AccountManager-ID contract, rather than
the separate Keycloak resource-server changes from the previous branch. Adapt
the controller and connection tests to the existing `InternalSecurity` API:
one `X-Gateway-Secret` and one `X-Account-Manager-Id`. Reject missing, invalid and
duplicate identity headers before resolving GraphQL fields. Use the existing
test-owned credential fixture; do not reference JWT test helpers or configuration
classes absent from this branch. Retain the GraphQL transport, typed resolver and
business workflow. The earlier Keycloak sections describe work on the other branch,
not an authentication migration included in this main-based GraphQL cleanup.

## 2026-12-07 Reconcile GraphQL transport with the merged Keycloak implementation

This branch now includes the Keycloak resource-server code. Its single-argument
`InternalSecurity.requireCaller` validates an Authorization bearer token; the
controller still passed the shared secret and account ID from the previous branch
base, causing compilation to fail. Supersede the branch-only adaptation above:
authenticate exactly one Authorization header, and keep the existing JWT validator
and USER/ADMIN authorization. Do not add a legacy shared-secret overload or fallback.

Restore the connection test's access-token setup using its existing ephemeral RSA
key/JWKS helper. Verify invalid/duplicate bearer credentials, rejection of the old
identity headers, and signed tokens without an application role before work can be
published. Keep all GraphQL, queue, storage and generation behavior unchanged.
