# TextToSpeechManager live connections

From this directory, `.\mvnw.cmd test` runs units; `.\mvnw.cmd verify` also runs
self-contained integration/contract tests. Neither command proves deployed
RabbitMQ/MinIO/service connectivity. `.\mvnw.cmd -Plive-connections verify` runs
units and the explicit real connection suite. Missing dependencies/settings cause
failures, not skips. Reports are in `target/live-connection-reports`.

GitHub Actions starts the broker and stores using `docker compose -f docker-compose.yml`.
The explicit file excludes the root override's development startup chain, so the
connection job does not also start Keycloak, AccountManager or unrelated services.
The job validates both base and staged configurations before starting containers,
and uses the same explicit base file when removing its disposable volumes.

Create the ignored `.local/live-connections.properties` file if using file-based
settings, then supply actual settings and internal
credentials. Environment variables override the file; `LIVE_TEST_CONFIG` selects an
alternative file. Run real MySQL, MinIO and RabbitMQ. Maven packages
the actual TTS application before the live tests start. A TTS-owned test-only fixture
launches that JAR on an unused port, with the ElevenLabs URL forced to a local
non-forwarding HTTP mock and a dummy API key. It removes any inherited ElevenLabs
key. No paid provider credentials are needed. The signed MinIO URL must be reachable
from the test process. Use a dedicated test environment, never production.

## Hosting TTS for another project's connection tests

The helper lives entirely inside this project's `src/test/java`. RecapManager
imports no TTS Java classes. CI starts `SpeechTestHost` separately before running
Recap's tests. The host uses this project's `.local/live-connections.properties`
and environment overrides, including the ordinary `MYSQL_*` settings above.

For a local PowerShell run from this directory, prepare those settings first, then:

```powershell
.\mvnw.cmd -DskipTests package dependency:build-classpath "-Dmdep.outputFile=target/live-classpath.txt" "-Dmdep.includeScope=test"
$dependencies = Get-Content target/live-classpath.txt -Raw
java -cp "target/test-classes;target/classes;$($dependencies.Trim())" dk.ek.gruppe2.ttsmanager.connection.live.SpeechTestHost .local/tts-connection.properties
```

Leave that process running while Recap tests execute. After TTS is ready, the host
writes `.local/tts-connection.properties`; copy its non-secret connection settings
into RecapManager's own local connection-test properties. It includes the random
exchange/queue names and exact mocked audio response. Stop the host with Ctrl+C
after testing; it stops its TTS child process and cleans up its own broker resources.
The ElevenLabs endpoint/key are forced to the non-forwarding test provider; no paid
provider credentials are required. No test helper belongs in a published service image.

`SpeechConnectionsLiveIT` verifies two business connections:

1. A persistent real `RecapGenerated` event is published to the existing exchange,
   with mandatory routing and broker confirmation. A real queue consumer must be
   present. The test observes the actual speech job reaching READY in MySQL before
   making any GraphQL request, preventing GraphQL fallback from masking broken delivery.
   It then calls the actual GraphQL cache lookup, downloads signed MinIO audio and
   confirms that the job was reused without another generation attempt.
2. An authenticated HTTP CloudEvent is delivered to the real `/events/recap`
   endpoint. A successful response must correspond to a completed stored job.
   Redelivering the same event must leave its hash, state, attempts and update time
   unchanged. An actual GraphQL lookup and audio download verify reuse.

These tests publish unique text, call the actual provider adapter against the
mock HTTP server, then compare the downloaded MinIO object with its fixture bytes.
This verifies storage/transport, not playable speech quality. **Neither ElevenLabs
nor Ollama uses quota.** Recap's model is also mocked in tests. Production provider
code/configuration is unchanged.

Each test-owned TTS instance uses a random exchange/queue, so other TTS consumers
cannot pick up its work and call a real provider. Fixtures stop their process and
attempt to remove only their own broker resources. Jobs/objects remain in test
stores. Because the fixture starts real TTS, MySQL credentials need schema/write
permissions as well as the test's observation reads.

Application startup now applies Flyway migrations. The live suite checks that the
real MySQL vault contains a successful V1 entry in `flyway_schema_history`. Ordinary
`TtsMigrationsIT` uses H2 to exercise fresh creation, existing-job preservation and
repeat startup; those checks complement, rather than replace, the MySQL run.

The HTTP test emulates the event-delivery component with its configured event secret;
it does not install/prove Knative activation, ingress routing or RabbitMQ Source
deployment. The fixture starts the real local Rabbit consumer for the queue test.
To prove RecapManager itself publishes, run
[Recap's live suite](../recapManager/LIVE_CONNECTION_TESTS.md), which also documents
the full repository connection inventory. SceneManager has no TTS integration and
is not a dependency of these tests.
No other microservice is modified or simulated by production fixtures.

## GitHub Actions

[The connection workflow](../../.github/workflows/recap-tts-connections.yml) starts
real RabbitMQ, both vaults and MinIO from the owning Compose definitions, with
separate internal and event-delivery credentials generated and masked per run. No production repository secrets
or paid provider keys are required. The fixture starts the actual TTS process;
the Recap suite also starts its real application for their GraphQL connection.
Cleanup removes disposable CI containers/volumes and reports are uploaded.

StoryPathManager is not implemented and is deliberately not started or replaced.
CI runs the available Recap-to-TTS live scenario, not the two future StoryPath-
dependent live scenarios. Ordinary Recap contract tests remain self-contained.

See [architecture pattern recommendations](../recapManager/ARCHITECTURE_PATTERN_REVIEW.md).
