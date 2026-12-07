# RecapManager → TextToSpeechManager

The provider schema is [speech.graphqls](../../textToSpeechManager/src/main/resources/graphql/speech.graphqls).
TTS serves `POST /graphql` on its existing port (9093 locally). RecapManager uses
`SPEECH_GRAPHQL_URL`, including the scheme and `/graphql` path. Its local profile
and Compose definition already select the matching local address.

Send `Content-Type: application/json` and `Authorization: Bearer <access-token>`.
Both services validate the Keycloak signature/issuer/audience/lifetime and require
USER or ADMIN. Recap forwards its verified token unchanged; identity/role headers
are ignored. See the [security contract](GATEWAY_IDENTITY_CONTRACT.md).

```graphql
mutation GetOrCreateSpeech($text: String!, $waitMillis: Int!) {
  getOrCreateSpeech(text: $text, waitMillis: $waitMillis) {
    contentHash
    status
    audioUrl
  }
}
```

Example HTTP body:

```json
{
  "operationName": "GetOrCreateSpeech",
  "query": "mutation GetOrCreateSpeech($text:String!,$waitMillis:Int!){getOrCreateSpeech(text:$text,waitMillis:$waitMillis){contentHash status audioUrl}}",
  "variables": { "text": "The hero reached the village safely.", "waitMillis": 5000 }
}
```

This is a mutation because a cache miss creates/publishes work. Repeating it
reuses the existing job for the same text and TTS-owned settings. The caller does
not choose voice, model, format or content hash. `waitMillis` is a bounded polling
budget; zero is supported. TTS enforces its configured maximum.

A successful envelope contains `data.getOrCreateSpeech` with a 64-character hash,
`READY`, `PENDING` or `FAILED`, and a signed `audioUrl` for READY (otherwise an empty
string). Audio bytes stay in MinIO; RecapManager returns the URL without storing it.

Missing/invalid/duplicate bearer credentials return HTTP 401; valid tokens without
USER or ADMIN return 403. Input/generation errors use GraphQL `errors` with
`extensions.code=BAD_USER_INPUT` or `UNAVAILABLE`. Clients must inspect errors even
when HTTP is 200. Recap rejects partial/error envelopes, propagates authentication
failures, returns PENDING on a transport deadline, and preserves text with
UNAVAILABLE on other audio failures. Its HTTP timeout is wait plus configured grace.

RabbitMQ `RecapGenerated` and `SpeechRequested` contracts are unchanged. The
GraphQL mutation provides the same cache lookup and on-demand fallback as before.
The former gRPC endpoint has been removed; the GraphQL contract above is unchanged
by the TTS transport cleanup. HTTP envelope handling uses Armeria's GraphQL module.
