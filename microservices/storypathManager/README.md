# StoryPathManager

This Python service projects SceneManager events into a persistent SQLite database. A separate HTTP process serves the authenticated player's choices, oldest first, across all of their characters. Run one API and one consumer on the same host, pointing at the same durable database file.

## Configure GitHub login through Keycloak

1. In your Keycloak realm add the GitHub identity provider. Register its displayed redirect URI as the authorization callback URL for a GitHub OAuth app. Enter the GitHub client ID and secret in Keycloak and enable JSON Format.
2. Register the API client with client ID `storypathmanager`. Configure your frontend's OpenID Connect client for authorization code flow with PKCE S256 and its exact redirect URI. Add an Audience mapper for `storypathmanager` to the frontend client's access tokens.
3. Start login from the frontend using its OIDC client, with `kc_idp_hint=github` to select GitHub. If all users must sign in through GitHub, enforce that in the realm login flow. The API accepts a Keycloak RS256 bearer access token, checks the realm signature, issuer, expiration, and audience, and uses the signed subject for the ownership lookup.

[Keycloak server administration guide](https://www.keycloak.org/docs/latest/server_admin/)

## Start locally

Use Python 3.12 and an accessible RabbitMQ vhost shared with SceneManager. Run these commands from this directory. Set the same environment in both process terminals.

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
export KEYCLOAK_ISSUER='https://login.example.org/realms/story'
export AMQP_URL='amqp://guest:guest@localhost:5672/%2F'
export HISTORY_DB="$PWD/history.sqlite3"
python worker.py
```

In the second terminal, activate the environment and run:

```sh
uvicorn api:app --host 127.0.0.1 --port 8000
```

Use a dedicated RabbitMQ account in deployment. Put the API behind HTTPS. Start the consumer before publishing the first choice so its durable queue and binding exist. The worker declares the durable topic exchange `scenemanager.events` and binds its own queue to `player-choice.made`. It acknowledges after commit. Redelivery of an identical event is safe. Invalid events, unsupported versions, and conflicting duplicate IDs go to `storypathmanager.player-choice.dead`. Override the consumer queue name with CHOICE_QUEUE. Use persistent messages at the producer for broker restart durability.

## Establish ownership

The v1 event contains only a character identifier. An operator or a trusted character-provisioning process must bind that permanent character ID to its verified owner's Keycloak subject. Obtain the association from the authoritative character system. For example, with KEYCLOAK_ISSUER and HISTORY_DB set as above:

```sh
python history.py char-123 '<owner-keycloak-sub>'
```

This association can be made before or after ingestion. Unbound choices remain stored and invisible. Rebinding to a different owner fails. This model assumes character IDs are globally unique and never transferred or recycled. Games with transfers need the owner at choice time or versioned ownership facts.

## Query

Set ACCESS_TOKEN to the frontend's Keycloak access token and run:

```sh
curl -sS http://127.0.0.1:8000/graphql \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"query":"{ myStoryPath(limit: 50, offset: 0) { eventId occurredAt characterId sceneId sceneVersion choiceId choiceLabel beat destinationSceneId } }"}'
```

Pages contain at most 100 choices. Equal timestamps sort by event ID. Late arrivals can shift offset-based pages. The supplied AsyncAPI has a typo in the sceneVersion property and shows numeric scene, choice, and destination IDs despite declaring strings. The consumer treats sceneVersion as a positive integer, accepts either ID representation, and preserves string IDs including leading zeroes.

## Verify

```sh
pip install httpx
python -m unittest -v
```

The test exercises the delivery callback, SQLite persistence, signed-token validation and HTTP GraphQL reads. It substitutes a local public key for the realm JWKS lookup and a mock RabbitMQ channel for live delivery.
