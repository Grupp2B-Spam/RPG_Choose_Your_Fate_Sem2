# Staged local startup

Run the root project normally:

```shell
docker compose up -d
```

Compose automatically loads `docker-compose.override.yml` with the root file.
Its `depends_on` conditions provide staging; the order of include entries does not.
Enable Java containers and frontend using the existing Compose `prod` profile:

```shell
docker compose --profile prod up -d
```

The `prod` profile also starts the gateway used by the frontend. The `gateway`
profile remains available for explicitly selecting the gateway and frontend.
Add `--build` when rebuilding images.
Compose profiles select containers, independently of Spring profiles.

## 2026-12-04 MongoDB health-check overhead

The root MongoDB health check launches `mongosh`. Poll every 30 seconds instead
of every 5 seconds, allow 15 seconds per probe, and allow a 60-second startup
grace period before counting failures. The grace period does not suspend probes.
This reduces repeated shell startup overhead on the 8 GB development host; it is
not a confirmed fix for the reported stall. Database and cache limits are unchanged,
and SceneIndexer still waits for an authenticated MongoDB ping to succeed.

## Stages

Keycloak → RabbitMQ → Account → StoryContent → TTS → Recap → Character →
Scenes → frontend/gateway.

Each service stage starts its stores before its application. The next store waits
for the previous stores' health checks and, when enabled, the previous application.
Application gates use `required: false`, so disabled `prod` applications do not
prevent starting the stores. Keycloak and Alpine Java containers receive TCP
health checks: these confirm that their listeners accept connections, not that
all business integrations work. TTS retains its existing `/health/ready` probe.
SceneIndexer has no readiness endpoint; SceneManager waits for its running state,
and the frontend likewise waits for SceneManager's running state. Their application
initialization can still overlap.

Unhealthy required dependencies block downstream stages. Existing running containers
are not stopped to replay the sequence. For a fresh startup, first run:

```shell
docker compose down
```

Volumes are preserved. Staging reduces overlapping initialization peaks, but does
not fix database permissions, increase memory caps, or lower steady memory usage.
Image pulls/builds are separate and may still run concurrently.

## Decision: root-only Compose ordering

Use the automatic root override rather than a PowerShell launcher. Keep service-owned
Compose files independent; local ordering applies only when running the root project.
The PowerShell launcher has been removed. Maintain the dependency chain when adding
services and validate default, prod and gateway profiles for missing dependencies
and cycles. Compose also shuts services down in reverse dependency order.

Explicit `-f docker-compose.yml` commands do not automatically load the override;
specify `-f docker-compose.yml -f docker-compose.override.yml` to retain staging.
Running from an individual service directory does not use this root ordering.

References: [startup ordering](https://docs.docker.com/compose/how-tos/startup-order/)
and [overriding included services](https://docs.docker.com/compose/how-tos/multiple-compose-files/include/).
