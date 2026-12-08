# RecapManager architecture decisions

## 2026 12 02 Pattern review must recommend concrete changes

Status: clarified by the user. Evaluate each pattern against actual service
responsibilities and existing code. Identify where a change would help, what is
already covered, and which patterns should not be added. Patterns that do not fit
are not implementation requirements. The [revised review](ARCHITECTURE_PATTERN_REVIEW.md)
proposes generation coordination only when requests can overlap; that proposal is
not approval to implement it. Existing checkpoints, atomic outbox writes and
optimistic concurrency remain the baseline.

## 2026 12 02 Port character-request regression cases from the monolith

Status: requested by the user. The old TTS unit tests for null/unknown character
IDs now belong in Recap's AiService unit suite, because TTS no longer owns character
lookups. Keep the original scenario IDs and names, adapting exceptions to request
validation and StoryPath failure propagation. Do not generate or save narratives
when those requests fail. No dedicated AI/recap test suite exists in the old test
tree. [Source revisions and the complete port map](../textToSpeechManager/LEGACY_TEST_PORTS.md)
distinguish these adapted legacy cases from newly designed tests.

## 2026 12 02 Real connections with both paid providers mocked

Status: accepted by the user. Keep ordinary verification self-contained. Add an
explicit `live-connections` Maven profile that fails for missing configuration or
unavailable services. Mock Ollama and ElevenLabs inside tests to avoid quota; start
the real Recap app on loopback with this forced test URL. StoryPath, TTS, Keycloak,
RabbitMQ and stores remain actual connections. No runtime mock profile is restored.
Launch test-owned TTS with its provider URL/key forced to a non-forwarding HTTP
mock and dummy key, using isolated RabbitMQ resources. Never call paid providers
from these tests. Live work still persists test data. Use isolated stores.
See [setup and connection inventory](LIVE_CONNECTION_TESTS.md). The separate
[pattern review](ARCHITECTURE_PATTERN_REVIEW.md) contains recommendations only;
no new patterns are approved or implemented by this test change.

## 2026 12 02 GitHub Actions and pending StoryPath integration

Status: accepted by the user. Run both ordinary suites and available real
connections in a dedicated Actions workflow. Start real RabbitMQ, both vaults,
MinIO, disposable Keycloak and test-owned Recap/TTS applications automatically.
Generate temporary credentials; no paid-provider repository secrets are used.
StoryPathManager is not implemented yet: leave its client/contract ready without
launching it or substituting a fake service. CI selects the available Recap-to-TTS
live scenario; the two StoryPath-dependent live scenarios remain future work.

This log records RecapManager decisions, their reasons and consequences. Add a
dated entry when a decision is accepted, changed or superseded. Proposals remain
explicitly marked until agreed. Dates use Europe/Copenhagen time.

The entries below were recorded on 2026-11-27 from decisions already agreed during
the service's development; this is the recording date, not a new approval date.
TextToSpeechManager's internal decisions are recorded separately in
[TEXT_TO_SPEECH_MANAGER_DECISIONS.md](../textToSpeechManager/TEXT_TO_SPEECH_MANAGER_DECISIONS.md).

## 2026 11 27 Service boundary and incremental narratives

Status: accepted, carried forward. RecapManager owns saved summaries/recaps and
their processing checkpoints in its own MySQL recap vault. It does not use the
monolith's secondary datasource or own raw character path choices. Retrieve new
journey entries from StoryPathManager over gRPC using the saved checkpoint.

Combine new entries with the saved narrative, then replace the saved narrative
and advance its checkpoint only after successful generation. If no new entries
exist, return the saved narrative without regeneration or a narrative write.
Every successful request returns the requested narrative, updated first when
needed. This avoids repeated processing of already summarized choices.

## 2026 11 27 HTTP endpoint and versioning

Status: accepted, carried forward. Run on port 8090. Keep
`POST /choose-your-fate/ai/ask` and declare supported versions on endpoint methods,
selected through `X-API-VERSION`. Version 1 preserves text responses; version 2
adds optional audio. Use the existing controller rather than a second controller
for the same recap flow. Endpoint versions are not governed by one global API
version number.

## 2026 11 27 Preserve usable implementation

Status: accepted, carried forward. Adapt existing services and AiTools methods to
the new retrieval and persistence flow. Replace code only where it is no longer
usable; avoid unnecessary rewrites across the project. This preserves established
behavior and makes the migration easier to review.

## 2026 11 27 Caller identity and character access

Status: accepted, carried forward. Validate caller JWTs in the microservice even
when requests pass through a gateway. Forward the caller's token on outgoing gRPC
queries. Do not put user JWTs in RabbitMQ events. Issuer, audience and role mapping
come from deployment configuration rather than guessed identity-provider values.

Character ownership is checked through the CharacterManager lookup boundary,
with retrieval mocked while that integration is unavailable. Unknown ownership
must not grant access. This keeps authorization tied to current ownership rather
than stale character IDs embedded in a token.

## 2026 11 27 Speech integration and publication

Status: accepted, carried forward. Begin queued narration with `PATH_SUMMARY`, the
character summary used by the frontend. Publish changed summary work through real
RabbitMQ. Persist the publication intent with the narrative so a committed change
does not silently lose its event.

Query TextToSpeechManager through gRPC for cached or missing audio. Wait within a
bounded timeout and report `PENDING` if it is still generating. Reuse audio by the
existing content hash, which includes exact text, voice, model and output format.
Keep the voice/model defaults consistent with the old backend. TextToSpeechManager
owns audio generation/storage; RecapManager does not implement those internals.

## 2026 11 27 External substitutes and meaningful tests

Status: accepted, carried forward. Mock outgoing data retrieval until other teams'
services are available; do not retrieve from the monolith or create their services
as substitutes. Application RabbitMQ publishing remains real.

Group tests into unit, integration and connection tests. Focus on this service's
business rules and integration contracts. Improve weak assertions or remove
redundant checks rather than retaining tests that only prove framework behavior
or mock setup. Tests using a mocked RabbitTemplate do not prove broker connectivity.

## 2026 11 27 Version gated Docker Hub publication

Status: accepted, carried forward. Publish a Docker image when RecapManager's own
project version in `pom.xml` changes on `main`, after tests pass. Pull requests and
manual runs validate without publishing. Use the shared `DOCKERHUB_USERNAME` and
`DOCKERHUB_TOKEN` repository secrets with a separate `recap-manager` image.

Runtime credentials stay outside the image and are supplied at deployment. The
workflow tests, builds and publishes; it does not deploy the running service.

## 2026 11 27 Architecture diagram scope

Status: accepted. Apply architecture updates only to the working duplicate,
`architecture-chooseYourFate-revision-level-2.drawio`. Keep the original Patrick
diagram unchanged as a reference unless explicitly instructed otherwise.

## 2026 11 27 Local integration ownership

Status: accepted by the user. Keep the recap vault in this service's existing
Compose file. Speech MinIO and metadata infrastructure belong exclusively in
TextToSpeechManager's Compose file, included by the root alongside this service.
Reuse the root's shared RabbitMQ broker rather than defining a second local stack.

For local integration, the opt-in combination of local and local-integration
profiles supplies a fixture language model that invokes the existing AI tools.
It keeps persistence and publishing real while avoiding an external LLM dependency.
The ordinary local profile still uses the configured model. Neither profile is a
production deployment configuration. See ../textToSpeechManager/LOCAL_SETUP.md.

## 2026 11 27 Speech configuration belongs to TextToSpeechManager

Status: accepted by the user. Remove voice/model/output-format settings and audio
hash calculation from RecapManager. Its speech gRPC request sends only the saved
narrative and bounded wait; TextToSpeechManager chooses its configured synthesis
settings and returns the audio identity. Forward that identity in the existing
HTTP version 2 response. If no speech response arrives, contentHash is null;
RecapManager cannot know the remote audio identity in advance.

The transactional outbox still commits with the narrative. RecapGenerated version
2 sends the saved text, character, request type, checkpoint and summary version,
without synthesis settings or an audio hash. Default routing is recap.generated.v2.
Existing pending outbox payloads are not rewritten; the new TTS consumer accepts
older queued recap events while ignoring their superseded synthesis fields.
Deploy/update both services together and align any routing-key overrides.

Keep the existing request helper, client, AI tools, persistence and outbox flow;
change only the parts that previously decided the speech service's configuration.

## 2026 11 27 Shared local broker credentials

Status: requested by the user. Align broker credentials in the base/local Spring
properties and this service's Compose file with the shared broker's local account:
rabbitmq/rabbitmq. Prefer RABBITMQ_USERNAME, falling back to the legacy
RABBITMQ_USER alias, with identical precedence for all shared-broker clients.
Database defaults already match their owning vaults and remain unchanged.
Existing RabbitMQ accounts require an explicit non-destructive password/account
update; changing container environment values alone does not migrate its volume.

## 2026 11 27 Self-contained local speech connection

Status: requested by the user. RecapManager's local Spring profile declares the
actual speech gRPC client, localhost:9093 target and plaintext local transport in
application-local.properties. Starting the service in VS Code or through Maven
must not require SPEECH_MODE, SPEECH_GRPC_TARGET or SPEECH_GRPC_PLAINTEXT shell
variables. TextToSpeechManager already publishes the matching local port.
The local-integration profile substitutes only the language model; the local
speech connection is real. Other teams' retrieval fixtures remain in place.
The service-owned local Compose file likewise selects the real client and local
plaintext transport, using text-to-speech-manager:9093 on the Docker network.
Optional deployment overrides remain supported; they are not prerequisites for
the two supported local execution paths.

## 2026 11 27 Explicit VS Code local launch configuration

Status: implementation fix for the reported startup failure. The VS Code launch
must select local,local-integration and use recapManager as its working directory
when the full repository is open. A nested .vscode configuration is not the root
workspace's launch configuration. Provide the named RecapManager (local integration)
entry in both workspace layouts, while preserving the existing local-only entry
for the configured real model. IDE launch files remain local ignored settings.

Do not change the deployment/default security profile to bypass its missing
issuer configuration. The logged failure was a launch-profile selection problem;
the database connection and JPA initialization had already succeeded.

## 2026 11 27 StoryPathManager contract handoff

Status: requested by the user. Document the existing StoryPath gRPC consumer
requirements in contracts/STORYPATH_GRPC_CONTRACT.md and keep the canonical
wire schema in src/main/proto/storypath/v1/story_path.proto. Annotate that proto
without changing field numbers, types or behavior; do not duplicate the schema
or implement the other team's provider.

The handoff includes data fields, ProtoJSON examples, exclusive checkpoints,
fixed-snapshot pagination, no-additions behavior, JWT forwarding, current client
limits and failure handling. Mark provider addresses, trust/audience/roles,
weight conventions and proposed error choices as requiring team agreement.
Keep retrieval mocked until the integration is agreed and configured. Existing
AI tools, checkpoint persistence and publication behavior remain the same.

## 2026 12 02 AccountManager login boundary and authenticated gateway context

Status: accepted by the user. Follow AccountManager's README: login, registration,
user tokens and browser sessions remain on the authentication side. RecapManager
verifies a Keycloak service-account token identifying the trusted gateway and
accepts its verified `X-Account-ID` / `X-Account-Roles` context. Require the exact
trusted service subject, intended audience, issuer, signature and token lifetime.
Do not treat the gateway service subject as the player's ownership ID or use its
realm roles as player permissions. Forward the verified context over gRPC to TTS
and on each StoryPath page. Keep existing ownership and ADMIN rules.

This supersedes the simulated local PEM trust and direct user-token forwarding.
Remove the token generator, PEM decoder, local JWT Compose override, key mounts,
legacy role-mode settings and local key files. Local profiles keep their data/AI
fixtures but use the same authentication boundary as deployment. No login client,
AccountManager session lookup, token issuance or other service implementation is
added. Configuration uses AccountManager's public issuer and separate backchannel
address. Audience and actual gateway subject must be supplied by their owners;
empty subject allowlists fail closed. See
[the gateway identity contract](contracts/GATEWAY_IDENTITY_CONTRACT.md) for the
sender prerequisites, headers, transport requirements and receiving behavior.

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

## 2026 12 02 Keep recaps specific to each character

Status: accepted. The proposed reusable recap cache and character-name substitution
were withdrawn before completion because of the additional correctness risks.
Keep narratives keyed by character and narrative format, together with the processed
StoryPath sequence and optimistic version. Fetch only newer choices and combine them
with that character's saved narrative. Return the saved text unchanged when there are
no additions. Keep the minimal character/account association and verify ownership
against each fresh StoryPath response. Do not introduce shared recap keys, generic
templates, or a caller-supplied presentation name.

This does not change TTS's existing audio reuse for identical text and synthesis
settings, or the independent idempotency, snapshot and message-handling decisions.

## 2026 12 02 Keep connection-test projects independent

RecapManager must compile and test without TTS source directories or Java test
helpers on its classpath. Remove the sibling-project test-source registration.
Live Recap tests connect to an independently started TTS instance using network
and broker settings. GitHub Actions owns orchestration; TTS owns its test runner
and mocked ElevenLabs provider. Recap still mocks Ollama within its own tests.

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

## 2026 12 03 Build the RecapManager image from source

The Dockerfile builds the application and generated protobuf classes using this
project's Maven wrapper in a Java 21 build stage. The runtime stage copies the
resulting JAR from that stage. Docker Compose needs no host Maven installation
or prebuilt `target` directory. Docker's context includes only the build inputs;
local credentials and host build outputs remain excluded. Tests still run in CI
before publishing. TTS already uses this source-build approach.

## 2026 12 03 Start RecapManager without a Compose profile

Status: requested by the user. Remove the `prod` Compose profile requirement so
RecapManager starts with the default stack using `docker compose up -d` from the
repository root. Use `--build` when rebuilding images after source changes.

## 2026 12 03 Pass Ollama settings into the Recap container

Compose forwards the existing AI enablement, Ollama URL, model and temperature
variables to RecapManager. The Docker default URL is `http://host.docker.internal:11434`
for Ollama running on the developer's PC; `localhost` inside the container points
to the container itself. Host Java runners retain their `localhost` default.
The legacy database/failover settings are not reused for these service-owned vaults.

## 2026 12 03 Public exam API documentation

Swagger UI and the OpenAPI JSON are accessible without authentication in every
Spring profile, as requested for the exam project. Remove the public-docs toggle
and its Compose setting. Application endpoints still require authenticated
internal caller context and ownership checks. Documentation is served by the
application, so it remains unavailable if the service itself cannot start.


## 2026 12 03 Java containers require the Compose prod profile

At the user's request, Java application containers use the Compose prod profile.
A normal docker compose up -d starts infrastructure; docker compose --profile prod up -d
includes application containers. This is a Compose startup selection and does not
change the application's Spring profile. Explicitly targeting a service can also
start it without enabling the profile.

## 2026 12 03 Manual saved-narrative seed only

Provide tools/sql/seed_demo_recaps.sql for manually seeding existing recap tables.
The user explicitly declined a separate test setup or a StoryPath replacement.
Seed saved summaries/recaps and their checkpoints without altering existing rows,
adding raw-choice tables, fabricating ownership or queueing narration work. The
script is not loaded automatically and does not change normal request behavior.

## 2026 12 03 Extend the seed to related recap-owned tables

The user clarified that all recap-vault tables should contain related seed data.
Extend the same manual SQL script with missing character_ownership associations
and pending RecapGenerated v2 outbox records for the existing demonstration
character IDs. Preserve existing narratives and ownership. Build outbox payloads
from the stored narrative/checkpoint/version and publish PATH_SUMMARY only, as
the application does. Re-running can requeue delivered messages; TTS's normal
text/settings cache controls audio reuse. No StoryPath substitute, new runtime
profile or provider invocation is added to the script itself. This supersedes
the earlier decision to leave ownership and outbox tables unseeded.

## 2026 12 03 Audio storage belongs exclusively to TTS

Remove inherited audio blob/timestamp fields from CharacterPath, its response DTO
and the manual seed. Remove local audio-clearing code from
summary persistence. The current request flow already obtains status and a signed
download URL through the TTS gRPC client; it does not persist audio bytes or URLs
in the recap vault. TTS owns audio metadata and MinIO objects. Keep the original
initialization SQL unchanged and apply schema changes through versioned migrations.
Flyway applies V4__remove_legacy_audio_columns.sql after V1-V3 and records its
version/checksum. It checks the configured database's columns before ALTER TABLE
to accommodate vaults already cleaned manually. It does not change narratives,
checkpoints or TTS storage.

## 2026 12 03 Track database evolution with Flyway

Replace the manually enumerated spring.sql.init schema list with Boot's Flyway
starter and the MySQL Flyway module. Versioned scripts in db/migration own schema
evolution. Flyway creates flyway_schema_history, runs only pending versions before
JPA starts, and validates checksums on subsequent starts. Applied migrations must
remain unchanged; add V5 and later migrations for future changes. Basic Spring SQL
initialization is disabled, and Flyway clean is disabled.

Preserve 01_schema_recap_vault.sql byte-for-byte as the historical Docker initializer.
V1 contains its table definition without schema selection so an empty configured
database can also be migrated directly. V2/V3 retain the prior additive outbox and
ownership DDL. Non-empty pre-Flyway vaults automatically baseline at version 0;
this intentionally adopts the configured service database without skipping V1-V4.
Their CREATE TABLE IF NOT EXISTS statements preserve existing rows. The target
must be the recap service's database, not another service's schema. New empty vaults
run V1-V4 without a baseline marker. Manual development seeds remain separate and
must never insert or modify Flyway history.

RecapMigrationsLiveIT verifies fresh migration and legacy-data preservation against
real MySQL in the existing live CI job, using isolated generated schemas. A second
Spring startup validates history and has no pending migrations. These tests require
schema creation/removal privileges in the dedicated test database server; they
do not call AI or TTS providers. Ordinary verification remains self-contained.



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

## 2026-12-07 Use the explicit base Compose file for connection CI

Recap/TTS connection CI starts only RabbitMQ, recap vault, TTS metadata vault and
MinIO before launching the test-owned applications. Select `-f docker-compose.yml`
for both startup and cleanup so the local staged override does not start unrelated
applications. Correct that override's obsolete `scenes-mongo` reference to the
Scenes-owned `mongo` service. Validate both Compose models before CI container
startup; actual connection tests and paid-provider mocks remain unchanged.


## 2026-12-07 Align the real StoryPath provider with verified Keycloak ownership

StoryPath's recap query now accepts the same Keycloak bearer token Recap already
validates and forwards. Its response returns `ownerSubject`, not a numeric
AccountManager ID. StoryPath authorizes the exact issuer/subject binding before
returning history; Recap retains its own subject comparison and local association.
No ADMIN ownership bypass, shared-secret fallback or runtime identity mock is added.
The existing incremental history, atomic summary/checkpoint save and audio flow
are unchanged. Host and Compose endpoint defaults now match StoryPath's actual
8091/8080 ports. Legacy account-only ownership must be bound to a verified
Keycloak identity by a trusted operator; existing migrations are preserved.


## 2026-12-07 Join the account deletion saga, keyed by owner and by character

Recap takes part in the account deletion orchestrated by AccountManager. Three
synchronous internal endpoints under `/internal/deletion`, reachable only with the
`ACCOUNT_DELETION` realm role: `mark` takes a semantic lock on this service's rows,
`unmark` releases exactly what one saga took, and `purge` hard-deletes them once the
grace period has run out. The response is the confirmation; there is no second message
back and nothing to correlate.

Both keys are used. `character_ownership.owner_subject` is nullable and is
backfilled opportunistically from authorized reads, so some rows carry an owner and
some do not, and migration V5 left recaps whose ownership row was never written.
The character ids come from CharacterManager, which is the only participant that can
find a player's characters on its own. Taking the union of the two keys is cheaper
than deciding which one to believe, and a recap left behind is personal data left
behind.

The lock is `deletion_state`, with `deletion_saga_id` naming the saga that holds the
row. Both `CharacterOwnership` and `CharacterPath` carry a restriction that hides a
flagged row from every JPQL and derived query, so a pending character fails the
ownership check that each recap request passes through, and its recap cannot be
served, listed or updated. Accepting a StoryPath ownership claim is refused while a
row is flagged, so a hidden row is not overwritten by a fresh insert. The saga's own
statements are native SQL, because a deletion step written in JPQL would quietly
stop matching the moment it had flagged something.

TextToSpeechManager is deliberately not a participant: its audio is
content-addressed and shared between players. Recaps were considered for the same
exemption and do not qualify — a recap covers a whole playthrough, so a content hash
that exactly one player ever produces is a fingerprint of that player's session
under another column name.
