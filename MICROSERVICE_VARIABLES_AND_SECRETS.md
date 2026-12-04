# Microservice variables and secrets

Inventory checked against the repository configuration on 2026-12-03. Names only;
no actual credentials belong in this document.

Store non-sensitive settings in GitHub Actions **Variables**, and credentials in
**Secrets**. Use a separate GitHub Environment per service when names overlap:
for example, RecapManager and TTS need different `MYSQL_PASSWORD` values. A job
must select its GitHub Environment and explicitly pass variables/secrets to the
deployment. Adding them in GitHub does not automatically configure a container.

Settings with existing application defaults do not all need GitHub entries.
The optional lists below are tuning overrides, not required setup. Compose may
hardcode or rename an application's settings; those differences are noted below.

## Variables

### AccountManager

- `ACCOUNT_DB_URL`
- `ACCOUNT_DB_USERNAME`
- `ACCOUNT_WEB_ORIGIN`
- `OIDC_ISSUER_URI`
- `OIDC_BACKCHANNEL_ISSUER_URI`
- `ACCOUNT_SESSION_SECURE`
- Optional: `ACCOUNT_MANAGER_BIND_ADDRESS`, `ACCOUNT_MANAGER_PORT`.
- Compose helper: `OIDC_BASE_URL` supplies the default public issuer base URL.

### CharacterManager

- `MYSQL_URI`
- `MYSQL_USERNAME`
- `RABBITMQ_HOST`
- `RABBITMQ_PORT`
- `RABBITMQ_USERNAME`

### StoryContentManager

- `MYSQL_URI`
- `MYSQL_USERNAME`
- `RABBITMQ_HOST`
- `RABBITMQ_PORT`
- `RABBITMQ_USERNAME`
- Optional: `SERVER_PORT`.
- Compatibility alias: `RABBITMQ_USER`; prefer `RABBITMQ_USERNAME` for new settings.

### SceneManager

- `RABBIT_HOST`
- `RABBIT_USER`

The current MongoDB URI includes credentials and is listed under Secrets.

### SceneIndexer

- `RABBIT_HOST`
- `RABBIT_USER`

The current MongoDB URI includes credentials and is listed under Secrets.

### RecapManager

Keycloak settings (stored privately in root `.env`): `KEYCLOAK_ISSUER_URI`,
`KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_AUDIENCE`. Optional role settings:
`KEYCLOAK_ROLE_SOURCE`, `KEYCLOAK_ROLE_CLIENT_ID`.


- `MYSQL_URI`
- `MYSQL_USERNAME`
- `AI_OLLAMA_BASE_URL`
- `AI_OLLAMA_CHAT_MODEL`
- `AI_OLLAMA_TEMPERATURE`
- `STORYPATH_GRAPHQL_URL`
- `SPEECH_GRAPHQL_URL`
- `RABBITMQ_HOST`
- `RABBITMQ_PORT`
- `RABBITMQ_USERNAME`
- `RECAP_EVENTS_EXCHANGE`
- `RECAP_EVENTS_ROUTING_KEY`
- Optional: `AI_ENABLED`, `AI_STRIP_MARKDOWN`, `STORYPATH_GRAPHQL_DEADLINE_MILLIS`,
  `STORYPATH_PAGE_SIZE`, `STORYPATH_MAX_PAGES`, `RECAP_GENERATION_BATCH_SIZE`,
  `SPEECH_WAIT_MILLIS`, `SPEECH_DEADLINE_GRACE_MILLIS`,
  `RECAP_EVENTS_POLL_DELAY_MILLIS`, `RECAP_EVENTS_RETRY_DELAY_MILLIS`,
  `RECAP_EVENTS_CONFIRM_TIMEOUT_MILLIS`.
- Compose profile selector: `SPRING_PROFILES_ACTIVE` selects the Spring profile,
  independently of Docker Compose's `--profile` option.
- Compatibility alias: `RABBITMQ_USER`; prefer `RABBITMQ_USERNAME`.

### TextToSpeechManager

Keycloak settings (stored privately in root `.env`): `KEYCLOAK_ISSUER_URI`,
`KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_AUDIENCE`. Optional role settings:
`KEYCLOAK_ROLE_SOURCE`, `KEYCLOAK_ROLE_CLIENT_ID`.


- `MYSQL_URI`
- `MYSQL_USERNAME`
- `MINIO_ENDPOINT`
- `MINIO_PUBLIC_ENDPOINT`
- `MINIO_BUCKET`
- `MINIO_REGION`
- `RABBITMQ_HOST`
- `RABBITMQ_PORT`
- `RABBITMQ_USERNAME`
- `RECAP_EVENTS_EXCHANGE`
- `RECAP_EVENTS_ROUTING_KEY`
- `TTS_QUEUE`
- `SPEECH_VOICE_ID`
- `SPEECH_MODEL`
- `SPEECH_OUTPUT_FORMAT`
- Optional: `PORT`, `MYSQL_POOL_SIZE`, `AUDIO_URL_LIFETIME_SECONDS`,
  `TTS_MAX_CHARACTERS`, `TTS_MAX_WAIT_MILLIS`, `TTS_MAX_ATTEMPTS`,
  `TTS_LEASE_SECONDS`, `TTS_PROVIDER_URL`, `TTS_PROVIDER_TIMEOUT_SECONDS`,
  `TTS_MAX_AUDIO_BYTES`, `TTS_CONFIRM_TIMEOUT_MILLIS`.
- Local Compose aliases: `TTS_MYSQL_USERNAME` supplies the application's
  `MYSQL_USERNAME`; `TTS_RABBITMQ_HOST` supplies its `RABBITMQ_HOST`.
- Compatibility alias: `RABBITMQ_USER`; prefer `RABBITMQ_USERNAME`.

### Gateway

No additional application variables are exposed by the current gateway template.
Its service addresses are configured in the NGINX template. `ACCOUNT_WEB_ORIGIN`
is configured on AccountManager/Keycloak when the gateway is the browser entry point.

### Keycloak infrastructure

- `OIDC_BASE_URL` — root Compose maps this to Keycloak's `KC_HOSTNAME`.
- `ACCOUNT_WEB_ORIGIN` — used by the realm import for allowed redirect URLs.
- `KC_BOOTSTRAP_ADMIN_USERNAME`.

### RabbitMQ infrastructure

- `RABBITMQ_USERNAME` — root Compose maps this to `RABBITMQ_DEFAULT_USER`.
- Compatibility alias: `RABBITMQ_USER`.

### Frontend

- `VITE_API_URL`
- `VITE_ACCOUNT_LOGIN`

These are frontend build settings, visible to browser users. Never put secrets in
`VITE_` variables. Root Compose currently supplies literal build arguments; merely
adding GitHub variables does not override them.

### Scenes development dashboard

- `DASHBOARD_HOST`
- `PORT`
- `SCENE_MANAGER_URL`
- `SCENE_MANAGER_PUBLIC_URL`
- `RABBIT_HTTP_URL`
- `RABBIT_PUBLIC_URL`
- `RABBIT_USER`
- `AMQP_HOST_ADDRESS`
- `AMQP_DOCKER_ADDRESS`
- `MONGO_HOST_ADDRESS`
- `MONGO_DOCKER_ADDRESS`
- `SCENE_MANAGER_EXCHANGE`
- `UPDATE_QUEUE`
- `UPDATE_ROUTING_KEY`
- `DEAD_QUEUE`
- `CHOICE_ROUTING_KEY`
- `CHOICE_STORYPATH_QUEUE`
- `CHOICE_CHARACTER_QUEUE`
- `DASHBOARD_CONFIG_FILE`

The dashboard is a development tool, not another Java microservice. These settings
already have defaults. A selected dashboard configuration file can also supply
connection settings.

## Secrets

### AccountManager

- `ACCOUNT_DB_PASSWORD`
- `ACCOUNT_OIDC_CLIENT_SECRET`
- `ACCOUNT_GATEWAY_SECRET`

### CharacterManager

- `MYSQL_PASSWORD`
- `RABBITMQ_PASSWORD`
- Compose vault credential: `MYSQL_ROOT_PASSWORD`; Compose also uses it as the
  application's `MYSQL_PASSWORD`.

### StoryContentManager

- `MYSQL_PASSWORD`
- `RABBITMQ_PASSWORD`
- Compose vault credential: `STORY_CONTENT_ROOT_PASSWORD`; Compose also uses it
  as the application's `MYSQL_PASSWORD`.

### SceneManager

- `MONGODB_URI` — contains the SceneManager MongoDB credentials.
- `RABBIT_PASS`

### SceneIndexer

- `MONGODB_URI` — contains the SceneIndexer MongoDB credentials; use its own user.
- `RABBIT_PASS`

Root Compose maps the shared `RABBITMQ_PASSWORD` to each Scenes application's
`RABBIT_PASS`. Their MongoDB URIs are currently literal development values in
Compose; they need explicit deployment wiring to read GitHub secrets.

### RecapManager

- `MYSQL_PASSWORD`
- `RABBITMQ_PASSWORD`
- Compose vault credential/fallback: `MYSQL_ROOT_PASSWORD`; Compose currently
  uses this value as the application's `MYSQL_PASSWORD` too.

### TextToSpeechManager

- `MYSQL_PASSWORD`
- `RABBITMQ_PASSWORD`
- `MINIO_ACCESS_KEY`
- `MINIO_SECRET_KEY`
- `ELEVEN_LABS_API_KEY`
- `TTS_EVENT_SECRET`
- Local Compose aliases: `TTS_MYSQL_PASSWORD` supplies `MYSQL_PASSWORD`, and
  `TTS_LOCAL_MINIO_PASSWORD` supplies `MINIO_SECRET_KEY` and the MinIO root password.
- Local metadata vault administrator: `TTS_MYSQL_ROOT_PASSWORD`.

### Gateway

- `ACCOUNT_GATEWAY_SECRET` — must match AccountManager's session-check credential.
### Keycloak infrastructure

- `KC_BOOTSTRAP_ADMIN_PASSWORD`
- `ACCOUNT_OIDC_CLIENT_SECRET` — must match the AccountManager client's secret.

### RabbitMQ infrastructure

- `RABBITMQ_PASSWORD` — root Compose maps this to `RABBITMQ_DEFAULT_PASS`.

### MongoDB infrastructure

- `MONGO_INITDB_ROOT_PASSWORD` — MongoDB image setting. Current root/Scenes
  Compose files hardcode a development value rather than consume a GitHub secret.
- SceneManager and SceneIndexer database user passwords are provisioned by the
  current Mongo initialization script, not existing environment placeholders.
  Provision them privately and match their application `MONGODB_URI` credentials
  when preparing deployment; no new supported variable names are invented here.

### Scenes development dashboard

- `RABBIT_PASS`

### Docker Hub publishing

- `DOCKERHUB_USERNAME`
- `DOCKERHUB_TOKEN`

The username is not inherently confidential, but the existing RecapManager
publishing workflow explicitly reads both names from GitHub Secrets. Other image
publishing workflows are not created by this inventory.

### Other existing repository workflows

These are repository test settings, not additional microservice runtime settings:

- `K6_USERNAME`, `K6_PASSWORD` — performance workflow Secrets.
- `API_URL`, `BASE_URL` — URLs read from Secrets by the existing Playwright
  workflow. They are non-sensitive variables in principle, but the current
  workflow expects them under Secrets.
- `GITHUB_TOKEN` — supplied automatically by GitHub; do not create it manually.
- The old backend workflow also reads `ELEVEN_LABS_API_KEY`; that is separate from
  the Recap/TTS tests, which mock paid providers.

## Wiring and scope notes

- JDBC URLs above belong under Variables only when they contain no credentials.
  If a connection URL embeds credentials, store the complete URL under Secrets.
- Services sharing RabbitMQ must use credentials for provisioned broker users.
  Exchange/routing settings must agree between publishers and consumers.
- The Recap/TTS connection-test workflow generates temporary infrastructure and
  test-only signing keys and event-delivery credentials. It does not need real database, AI or ElevenLabs secrets.
- Runtime secrets are supplied when deploying/running containers, not baked into
  Docker images. The current Recap publishing workflow tests, builds and publishes;
  it does not deploy or inject the runtime settings listed here.
- The Account vault generates its administrator password through
  `MYSQL_RANDOM_ROOT_PASSWORD`; the application uses `ACCOUNT_DB_PASSWORD`.
- Several Compose values are literal local defaults. This inventory documents
  configuration; it does not change those files to consume repository settings.
- StoryPathManager has no implementation in this checkout, so its own variable
  contract cannot yet be listed. RecapManager's StoryPath client settings are above.
- The old monolithic backend is outside the microservice inventory. No secondary
  datasource/failover settings from it are needed by RecapManager or TTS.
