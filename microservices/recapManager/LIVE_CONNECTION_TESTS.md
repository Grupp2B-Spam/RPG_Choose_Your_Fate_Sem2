# RecapManager connection tests

Run commands from this service directory. Tests remain grouped by purpose:

| Command | What it proves |
| --- | --- |
| `.\mvnw.cmd test` | Unit business decisions with substituted dependencies. |
| `.\mvnw.cmd verify` | Units plus self-contained integration and transport/contract tests. These do not require deployed services. |
| `.\mvnw.cmd -Plive-connections verify` | Units plus actual cross-service connections. Missing settings, stopped dependencies and incompatible responses fail the run; nothing is conditionally skipped. |

Live reports go to `target/live-connection-reports`, separate from ordinary
`target/failsafe-reports`. A successful ordinary build is not evidence that the
deployed connections work.

`RecapMigrationsLiveIT` checks Flyway against actual MySQL: an empty schema, a
pre-Flyway schema containing saved narratives/ownership/outbox records, and a
second startup with no pending changes. It creates and removes only uniquely
named `recap_migration_*` schemas on the configured test server. Its database user
needs CREATE/DROP DATABASE privileges. GitHub Actions runs it alongside the TTS
GraphQL connection scenario using its disposable MySQL container; no AI/TTS provider
is contacted by the migration checks. To run just these scenarios manually:

```powershell
.\mvnw.cmd -Plive-connections "-Dit.test=RecapMigrationsLiveIT" verify
```

## Prepare a live run

### Repeat the local StoryPath client connection check (PowerShell)

Start the required containers from the repository root:

```powershell
docker compose up --build -d --wait --wait-timeout 180 storypath-manager recap-vault
```

Use a character already bound to the asserted account in StoryPathManager. The
local run on 2026-12-07 created character `190007001`, owned by account `42`, with
two choices. This fixture remains available in that local StoryPath database.
The following commands reuse the running containers' credentials without printing
or saving them. Run them from the repository root after startup completes:

```powershell
$storyContainer = docker compose ps -q storypath-manager
$recapContainer = docker compose ps -q recap-vault
$storyEnvironment = (docker inspect $storyContainer | ConvertFrom-Json).Config.Env
$recapEnvironment = (docker inspect $recapContainer | ConvertFrom-Json).Config.Env
$env:INTERNAL_GATEWAY_SECRET = ($storyEnvironment | Where-Object { $_ -like 'INTERNAL_GATEWAY_SECRET=*' }) -replace '^INTERNAL_GATEWAY_SECRET=', ''
$env:MYSQL_PASSWORD = ($recapEnvironment | Where-Object { $_ -like 'MYSQL_ROOT_PASSWORD=*' }) -replace '^MYSQL_ROOT_PASSWORD=', ''
$env:MYSQL_USERNAME = 'root'
$env:MYSQL_URI = 'jdbc:mysql://localhost:3307/recap-vault'
$env:STORYPATH_GRAPHQL_URL = 'http://localhost:8091/graphql'
$env:LIVE_TEST_ACCOUNT_ID = '42'
$env:LIVE_TEST_CHARACTER_ID = '190007001'

Push-Location microservices/recapManager
try {
    .\mvnw.cmd -B -ntp -Plive-connections '-Dit.test=RecapConnectionsLiveIT#storyPathReturnsTheActualOwnerAndIncrementalHistory' verify
} finally {
    Pop-Location
}
```

Expected result: `BUILD SUCCESS` and one live test with no failures or errors.
This check reads the saved Recap checkpoint and calls the real StoryPath endpoint
using RecapManager's production client. It does not generate a narrative or call
TTS. Reports are written under `target/live-connection-reports` in RecapManager.

### Full live suite prerequisites

1. Create a private `.local/live-connections.properties` file if using file-based settings.
   This directory is ignored by Git. Fill in actual addresses, credentials and
   bearer credentials; never commit them. Environment variables with the same names
   override this file. `LIVE_TEST_CONFIG` can select another properties file.
2. Run RabbitMQ, both MySQL vaults and MinIO. Start TTS separately using
   its own test runner and a mocked ElevenLabs provider. Set `LIVE_TEST_TTS_GRAPHQL_URL`,
   `LIVE_TEST_TTS_EXCHANGE`, `LIVE_TEST_TTS_QUEUE`
   and `LIVE_TEST_EXPECTED_AUDIO` to that instance's connection settings and expected
   mock response. RecapManager neither builds nor launches TTS and imports none of
   its source files. No ElevenLabs credential is needed. The returned signed MinIO URL
    must be reachable from the test process. StoryPath is needed only for the two
    history-dependent scenarios below; the dedicated StoryPath connection workflow
    starts it with an isolated database and prepared choices.
3. Use a dedicated test character and isolated Recap vault. Flyway applies the
   versioned migrations on startup, including the outbox/ownership tables.
    Existing pre-Flyway vaults are adopted at baseline version 0. The outbox must be empty
    before starting; no unrelated application instance should use this test vault. The
    client-only StoryPath connection check reads its saved checkpoint from the Recap
    vault, so that database and its initialized `character_path` table are required too.
4. Put at least one real unprocessed choice in StoryPath for this character before
   **each** run. StoryPath must return its actual Keycloak owner subject on every
   page, including empty responses. Use that subject for `LIVE_TEST_SUBJECT`.
   Pause concurrent writers while testing so the second request has no new choices.
5. For a manually managed run, supply `LIVE_TEST_ACCESS_TOKEN` and the matching
   `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_AUDIENCE`. StoryPath scenarios require `LIVE_TEST_SUBJECT` to match
   the token’s `sub` and the returned `ownerSubject`. CI's TTS host emits an ephemeral signed token and its
   test-only public JWKS endpoint; it does not exercise a real Keycloak login.
6. Run `.\mvnw.cmd -Plive-connections verify`.

Ollama and ElevenLabs are mocked inside test sources. The workflow starts the **real
RecapManager application** on a random loopback port and gives its Spring AI
adapter a local test Ollama HTTP server. This setting has higher precedence than
environment/application settings. The test model performs the actual AiTools
read/stage tool loop with synthetic narrative text; it cannot forward requests to
real Ollama or pull a model. `OllamaToolFlowCT` verifies this loop in the ordinary
suite. No production mock profile or runtime fixture is added. Do not start a
separate Recap instance for this test.

TTS's actual provider adapter calls the mock HTTP server; its returned fixture
bytes are stored in real MinIO and compared exactly after download. This tests
transport/storage, not playable speech quality. The real TTS process uses an
isolated exchange and queue with random names, preventing normally running TTS
consumers from receiving these tests' work. CLI arguments force the mock URL and
dummy key over inherited settings; the subprocess drops any inherited ElevenLabs
key. Neither mocked provider can forward requests. **No paid provider quota is used.**

Other connections remain real. Tests leave summaries/jobs/objects in dedicated
stores and attempt to remove only their own temporary broker resources. They do
not purge application queues or roll back distributed work. Timeouts bound waits.
Never point these tests at production.

## GitHub Actions StoryPath connection

[The StoryPath connection workflow](../../.github/workflows/storypath-recap-connection.yml)
starts StoryPathManager with its real MySQL and RabbitMQ dependencies, seeds an isolated
character owned by AccountManager `42`, verifies the real GraphQL response, and then runs
RecapManager's production `GraphQlJourneyHistoryClient` against that service. It uses no
paid provider or production identity.

[The Recap/TTS workflow](../../.github/workflows/recap-tts-connections.yml) remains
focused on RecapManager's migrations and TTS connection. It does not launch a replacement
StoryPath service or claim StoryPath-dependent tests as part of that workflow.

To run the same available Recap scenario locally:

```powershell
.\mvnw.cmd -Plive-connections "-Dit.test=RecapConnectionsLiveIT#recapProductionGraphQlClientReceivesCompletedSpeechFromTheRealTtsService" verify
```

## Assertions across the actual workflow

`RecapConnectionsLiveIT` covers:

- Real HTTP/GraphQL receivers authenticate internal credentials and the asserted
  AccountManager ID. Browser login/session checks are outside these services.
- The dedicated StoryPath connection workflow starts the real provider, sends authenticated
  incremental requests through RecapManager's production GraphQL client, and receives the
  actual character, account and choice data.
- A real HTTP v2 request enters RecapManager, uses mocked Ollama through real
  Spring AI/AiTools, commits the narrative/checkpoint to real MySQL and publishes
  its real persistent `RecapGenerated` event to RabbitMQ.
- An exclusive temporary observer queue verifies the publication's identity and
  body. It does not consume from or purge the application queue. Passive topology
  checks fail if the required real queue/exchange/consumer is missing.
- The test waits for the real TTS metadata vault to report READY **before** any
  audio lookup. This prevents GraphQL fallback generation from hiding broken event
  delivery. A second actual Recap HTTP request asks for audio, exercises the
  application-wired TTS GraphQL client, reuses the saved narrative without another
  model call, and downloads the returned signed MinIO audio.
- A separate test starts real Recap against independently running TTS, exercises its application-wired
  authenticated GraphQL client and verifies READY with the exact mock-provider bytes.

There is deliberately no assertion about the quality of an AI-generated story:
the provider is mocked, and narrative quality is not a connection requirement.

## Repository-wide connection inventory

The audit included all microservice folders, root/service Compose files, shared
contracts and the copied level-2 architecture diagram. Implementation stays inside
RecapManager and TTS.

| Connection touching these services | Coverage or limit |
| --- | --- |
| Gateway/frontend -> Recap HTTP | Real Recap HTTP listener, internal credential validation and trusted headers are exercised. The test acts as the gateway; this checkout has no actual gateway sender to execute. |
| Recap -> StoryPath GraphQL | Dedicated workflow starts StoryPathManager, seeds an isolated character, verifies the real GraphQL response, and runs RecapManager's production client against it. |
| Recap -> TTS GraphQL | Real client/server request and response, cache miss and subsequent reuse. |
| Recap -> RabbitMQ -> TTS | Actual Recap publication and actual TTS completion observed independently of GraphQL fallback. |
| Event delivery component -> TTS HTTP | TTS live suite sends authenticated CloudEvents. It proves TTS handling, not that Knative's RabbitMQ source is installed/configured. |
| Gateway -> AccountManager session check | Owned by those projects. Recap/TTS do not call Keycloak or validate browser sessions. |
| Recap -> Ollama HTTP | Explicit test-only replacement; real provider deliberately not tested. |
| TTS -> ElevenLabs | Actual provider adapter against a test-only HTTP mock; no paid calls. |
| TTS -> MinIO and metadata MySQL | Unique work, durable READY job and signed download compared against mock-provider bytes. |
| Recap -> recap MySQL | Real persisted summary/checkpoint verified after the HTTP request. |

AccountManager controls login and registration. Neither service calls its login
API or CharacterManager. Ownership arrives with StoryPath data. StoryContentManager,
SceneIndexer and SceneManager have their own content/choice event pipeline; it is
upstream of these contracts, not an additional direct Recap/TTS connection. The
repository's player-choice queues do not provide the missing StoryPath consumer.
SceneManager has no TTS integration and is not a planned TTS sender or a connection
test dependency. This clarification supersedes the earlier diagram interpretation.

See [TTS live tests](../textToSpeechManager/LIVE_CONNECTION_TESTS.md) for its event
delivery and cache assertions, and the [pattern review](ARCHITECTURE_PATTERN_REVIEW.md)
for recommendations only.
