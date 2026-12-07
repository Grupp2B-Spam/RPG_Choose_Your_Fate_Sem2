# StoryPathManager GraphQL contract for RecapManager

Status: implemented consumer and provider, aligned on Keycloak bearer ownership.
The provider implementation is in `microservices/storyPathManager`; its
[provider contract](../../storyPathManager/CONTRACT_DECISIONS.md) and
[canonical SDL](../../contracts/storypath-manager.graphqls) match this consumer.
The [consumer schema](storypath.graphqls) contains the recap subset.

RecapManager initiates an authenticated GraphQL query using `POST /graphql`.
Configure the full HTTP(S) URL with `STORYPATH_GRAPHQL_URL`. Host-side default:
`http://localhost:8091/graphql`; Compose: `http://storypath-manager:8080/graphql`. No RabbitMQ message is used for
journey reads and no StoryPath receiver is exposed by RecapManager.

```graphql
query GetChoicesAfter($characterId: Int!, $afterSequence: Long!, $pageSize: Int!, $snapshotSequence: Long!) {
  getChoicesAfter(characterId: $characterId, afterSequence: $afterSequence,
                  pageSize: $pageSize, snapshotSequence: $snapshotSequence) {
    characterId ownerSubject snapshotSequence hasMore
    choices { sequence choiceId fromScene toScene description consequence storyWeight }
  }
}
```

HTTP JSON has `operationName: "GetChoicesAfter"`, `query` containing the operation
above, and `variables` containing its arguments. Successful responses wrap the
page below in `data.getChoicesAfter`. Set `Content-Type: application/json` and
accept `application/graphql-response+json` or `application/json`.

`Int` is signed 32-bit. The custom `Long` scalar accepts and emits
nonnegative signed 64-bit values as canonical decimal strings, so cursors retain
precision in JavaScript. Recap sends strings and also accepts exact integral JSON
numbers in responses. No generated classes or shared Java project are required.

## Data RecapManager sends

Query arguments:

| Field | GraphQL type | Meaning |
| --- | --- | --- |
| `characterId` | `Int!` | Positive ID of the character whose actual journey is requested |
| `afterSequence` | `Long!` | Exclusive saved checkpoint; `0` means no choices have been summarized yet |
| `pageSize` | `Int!` | Positive maximum number of choices in this response; currently defaults to `100` |
| `snapshotSequence` | `Long!` | `0` starts a new read and captures the current highest journey sequence; later pages echo the first response's value |

The request does not contain the saved summary, a player-selected voice, or a
request to mark data as consumed. RecapManager combines returned choices with its
own saved summary.

## Data StoryPathManager returns

`JourneyPage`:

| Field | GraphQL type | Meaning |
| --- | --- | --- |
| `characterId` | `Int!` | Must equal the requested character ID |
| `snapshotSequence` | `Long!` | Fixed high-water mark for this read, never below the request's checkpoint |
| `choices` | `[JourneyChoice!]!` | At most `pageSize` choices, in strictly ascending sequence order |
| `hasMore` | `Boolean!` | Whether another page is needed to reach the same high-water mark |
| `ownerSubject` | `String!` | Required owning Keycloak subject on every page, including empty history; stable across the entire response set |


The character/account association comes from **this same response**. RecapManager
makes no CharacterManager lookup and has no separate ownership feed. `ownerSubject`
must be the exact Keycloak `sub` for this realm, never a numeric AccountManager ID.
StoryPath authorizes the token's exact issuer and subject before reading; Recap's verified caller must match the returned subject. There is no ADMIN bypass.
Missing, malformed or changing subjects fail closed. Return the owner even when `choices`
is empty, so an unchanged narrative is never returned using stale ownership.

RecapManager stores only `characterId` and `ownerSubject` as character business data
in its local `character_ownership` table, plus a database concurrency version. It
refreshes that association from each complete, validated journey response. It does
not store character profiles, stats or an account entity, and local data never
replaces the next request's StoryPath ownership check. The provider must authorize
access before returning another account's journey and must not silently return
an empty history for a forbidden, deleted or nonexistent character.

Each `JourneyChoice` contains:

| Field | GraphQL type | Required behavior |
| --- | --- | --- |
| `sequence` | `Long!` | Positive, stable journey event sequence for this character; strictly greater than the page's `afterSequence` and at most `snapshotSequence` |
| `choiceId` | `Int!` | Positive ID of the choice that was actually made; never use it as a cursor |
| `fromScene` | `String!` | Source scene label; empty string is accepted if unavailable |
| `toScene` | `String!` | Destination scene label; empty string is accepted if unavailable |
| `description` | `String!` | Non-blank description of the actual choice/event, used as narrative input |
| `consequence` | `String!` | Resulting consequence when supplied; otherwise empty string |
| `storyWeight` | `Int!` | Relative narrative importance; current consumer accepts the full int32 range, including zero |

Only choices actually made belong in the response, not a scene's available
options or summaries generated by another service. Example weights
such as `5` and `8` do not define an agreed scale. Character
biography, stats, flags, audio and pre-generated summaries are not required by
this contract.

## Incremental reads and snapshot rules

1. RecapManager reads its saved checkpoint and starts with `snapshotSequence=0`.
2. StoryPathManager captures the latest committed journey sequence and returns
   only `afterSequence < sequence <= snapshotSequence`.
3. If `hasMore=true`, RecapManager sends another request with `afterSequence`
   set to the last returned sequence and echoes the captured snapshot.
4. Every later response must preserve that snapshot. Choices created after it
   are left for the next complete read, even if they arrive during pagination.
5. A page with `hasMore=true` must contain at least one choice and must stop
   before the snapshot. The final page must end exactly at the snapshot.
6. If nothing is newer than the checkpoint, return `choices=[]`, `hasMore=false`
   and `snapshotSequence=afterSequence`. For an initially empty journey, all
   sequence values are `0`. An empty page must not hide a later unreturned choice.

Sequences may have gaps; the consumer does not require consecutive integers.
They must not reset, change meaning, or acquire late backfilled events at/below
an already exposed checkpoint. Two occurrences of the same choice ID must have
different journey sequences. Preserve entries needed for incremental reads; if
history/checkpoints can expire, agree an explicit recovery contract first.

Reads must not delete choices, mark them globally consumed, or advance a
provider-side cursor. Different narrative formats can have different checkpoints,
and a failed RecapManager update must be able to read the same range again.
Repeating the same request against an unchanged snapshot returns the same ordered
data. A newly started read may capture a newer snapshot.

## Request/response examples

The examples show query variables and response page values (inside `data.getChoicesAfter`).

Character 1 already has choices through sequence 2 summarized. To demonstrate
pagination, this example uses a page size of 1 and authenticated Keycloak subject
`42`. The current journey ends at 4.

First request:

```json
{
  "characterId": 1,
  "afterSequence": "2",
  "pageSize": 1,
  "snapshotSequence": "0"
}
```

First response:

```json
{
  "characterId": 1,
  "ownerSubject": "8c91237f-a039-40cf-8233-4488542f0ae7",
  "snapshotSequence": "4",
  "choices": [
    {
      "sequence": "3",
      "choiceId": 12,
      "fromScene": "Old bridge",
      "toScene": "Ruined tower",
      "description": "The hero discovered a ruined tower beyond the bridge.",
      "consequence": "A hidden entrance was revealed.",
      "storyWeight": 5
    }
  ],
  "hasMore": true
}
```

Second request:

```json
{
  "characterId": 1,
  "afterSequence": "3",
  "pageSize": 1,
  "snapshotSequence": "4"
}
```

Final response:

```json
{
  "characterId": 1,
  "ownerSubject": "8c91237f-a039-40cf-8233-4488542f0ae7",
  "snapshotSequence": "4",
  "choices": [
    {
      "sequence": "4",
      "choiceId": 13,
      "fromScene": "Ruined tower",
      "toScene": "Tower cellar",
      "description": "The hero explored the hidden cellar.",
      "consequence": "",
      "storyWeight": 8
    }
  ],
  "hasMore": false
}
```

If sequence 5 is committed while these pages are being fetched, it must not
appear in this snapshot. After a successful save, RecapManager's next read starts
after 4 with snapshot 0 and can retrieve sequence 5.

If no sequence 5 exists, a new request after 4 instead receives:

```json
{
  "characterId": 1,
  "ownerSubject": "8c91237f-a039-40cf-8233-4488542f0ae7",
  "snapshotSequence": "4",
  "choices": [],
  "hasMore": false
}
```

## Internal identity, transport and failures

RecapManager forwards the current verified Keycloak access token as an
`Authorization: Bearer` HTTP header on every page. StoryPath must validate it and
authorize access before returning the journey. No identity/role headers are trusted.
See the [security contract](GATEWAY_IDENTITY_CONTRACT.md), including the direct comparison between this owner subject and the token’s signed `sub`.

HTTPS is the default; the local profile uses HTTP. Redirects are disabled so
bearer credentials cannot be forwarded to another location.

HTTP 401 or GraphQL `extensions.code=UNAUTHENTICATED` propagates authentication
failure. HTTP 403 or GraphQL `extensions.code=FORBIDDEN` propagates access denial.
Other non-success statuses, timeouts, malformed JSON, GraphQL errors and partial
data all fail the read (HTTP 503 from Recap). They never become empty history.
Proposed provider error codes are `BAD_USER_INPUT`, `NOT_FOUND`,
`FAILED_PRECONDITION` and `UNAVAILABLE`; these all currently map to read failure.

The current defaults are a 3000 ms deadline **per page**, a page size of 100,
at most 100 pages and AI generation batches of 100 entries. These limits belong
to RecapManager and are configurable. The provider must not silently discard
remaining choices to satisfy a limit. The client rejects replayed/unordered
entries, wrong characters, changing snapshots, oversized pages, pagination with
no progress, and a final page that stops before the captured high-water mark.

## What RecapManager does after the read

All pages are fetched before generation. With new choices, the existing AI tools
combine them with the saved narrative. Only after every generation batch succeeds
does RecapManager save the combined narrative and new checkpoint in one
transaction. Saving a PATH_SUMMARY also records its RabbitMQ publication intent.
No successful save means no checkpoint advance. An empty successful read returns
the saved narrative without a model call, summary update or new publication.

See [the client](../src/main/java/dk/ek/gruppe2/recapmanager/storypath/GraphQlJourneyHistoryClient.java)
for the actual validation and internal identity forwarding, and
[existing connection tests](../src/test/java/dk/ek/gruppe2/recapmanager/connection/GraphQlClientsCT.java)
for executable examples. Those consumer tests use a test-only loopback HTTP provider.
StoryPath's `RecapOwnershipContractTest` separately exercises the actual GraphQL
endpoint, JWT/JWKS and ownership SQL. Neither substitutes for a deployed two-service
check; the live connection test described in `LIVE_CONNECTION_TESTS.md` performs that.

## Integration checklist

- Confirm the SDL and unchanged snapshot/checkpoint semantics, including recovery
  if journey history can be edited, removed or expire.
- Use the same Keycloak issuer/API audience in both services and reachable JWKS URLs.
- Return the owning Keycloak subject even when no new choices exist.
- Verify pagination, concurrent additions, unchanged history, rejected credentials
  and GraphQL error envelopes against the consumer tests.
- Set `STORYPATH_GRAPHQL_URL` to the host or Compose endpoint above. Provide a trusted
  issuer/subject ownership binding before running the live test; a numeric-only
  legacy binding is deliberately insufficient.
