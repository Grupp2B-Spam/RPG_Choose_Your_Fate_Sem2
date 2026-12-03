# StoryPathManager

Java 21 Spring Boot GraphQL service and RabbitMQ consumer. Place this directory and the adjacent contracts/storyPathManager directory under microservices. Maven packages the shared GraphQL schema into the executable jar. Existing SQLite databases from the Python implementation use the same tables and timestamp representation.

## Build and run

From microservices/storyPathManager, with a JDK 21 and Maven 3.9 installed:

```sh
mvn clean verify
export KEYCLOAK_ISSUER=https://login.example.org/realms/story
export AMQP_URL=amqp://guest:guest@localhost:5672/
export HISTORY_DB="$PWD/history.sqlite3"
java -jar target/story-path-manager-1.0.0.jar
```

Deploy one instance backed by a durable local database. Use deployment credentials for RabbitMQ and HTTPS for the public API. The service declares its queue, dead-letter queue and binding at startup. When switching from the Python worker, stop it before starting the Java service against the same queue.

## Connect a player

1. In Keycloak, add GitHub as a realm identity provider. Register its displayed redirect URI as the GitHub OAuth application's callback. Set the GitHub client ID and secret in Keycloak.
2. Configure the frontend OIDC client for authorization code flow with PKCE S256 and its exact redirect URI. Add an audience mapper that includes storypathmanager in the access token. The frontend can select GitHub with kc_idp_hint=github. To require GitHub for every login, configure the realm authentication flow accordingly.
3. Link a verified character owner using the trusted provisioning command below. Run it with the same issuer and database path as the service. It can run before or after event delivery. Unbound histories stay private. Character IDs must be permanent and cannot be transferred with this ownership model.

```sh
java -jar target/story-path-manager-1.0.0.jar bind char-123 '<keycloak-sub>'
```

4. Query the history with the frontend's Keycloak access token.

```sh
curl -sS http://localhost:8000/graphql \
  -H "Authorization: Bearer $ACCESS_TOKEN" -H 'Content-Type: application/json' \
  -d '{"query":"query Path($limit:Int){myStoryPath(limit:$limit){occurredAt sceneId choiceLabel destinationSceneId}}","variables":{"limit":20}}'
```

See [the integration variables](../contracts/storyPathManager/variables.md) for deployment settings, message fields, and pagination.
