# Microservices

For limited-memory machines, see [staged Compose startup](../COMPOSE_STARTUP.md).
The root `docker-compose.override.yml` adds startup stages and health checks to
ordinary `docker compose up`, without changing service-owned includes.

- [Recap Manager](recapManager/) generates recaps and optional narration.

- [AccountManager](accountManager/README.md) handles Keycloak sign-in, browser sessions, and player profiles in its MySQL Account vault.
- [API gateway](gateway/README.md) checks AccountManager sessions and forwards the verified ID to a protected test route.

- [RecapManager's StoryPath gRPC contract](recapManager/contracts/STORYPATH_GRPC_CONTRACT.md) describes the journey data and pagination required from StoryPathManager, with request/response examples.
- [TextToSpeechManager](textToSpeechManager/README.md) generates reusable audio with Knative activation, MinIO audio storage and a MySQL metadata vault.

Each service keeps its own architecture decisions and reasons:

[Run RecapManager and TextToSpeechManager locally](textToSpeechManager/LOCAL_SETUP.md).
Local dependencies are declared in the owning service's Compose file and included
by the root; RabbitMQ is shared root infrastructure.
The shared broker and its clients default locally to `rabbitmq` / `rabbitmq`.
Use `RABBITMQ_USERNAME` and `RABBITMQ_PASSWORD` for overrides; `RABBITMQ_USER`
remains a lower-priority username alias. The local setup guide documents all
store credentials and how to repair accounts in an existing RabbitMQ volume.

- [RecapManager decisions](recapManager/RECAP_MANAGER_DECISIONS.md)
- [TextToSpeechManager decisions](textToSpeechManager/TEXT_TO_SPEECH_MANAGER_DECISIONS.md)
# Add microservices to this folder.

CharacterManager -> Mikkel
AccountManager -> Alexander
StoryContentManager -> Patrick
RecapManager -> Sebastian
SceneIndexer -> Markus
SceneManager -> Markus

