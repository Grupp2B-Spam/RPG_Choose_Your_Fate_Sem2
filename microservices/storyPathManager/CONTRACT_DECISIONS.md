# StoryPathManager GraphQL contract

Status: accepted and implemented. This is the canonical provider contract for
StoryPathManager. The matching SDL is in [storypath-manager.graphqls](storypath-manager.graphqls).

RecapManager reads the actual choices made for a character. StoryPathManager
owns the journey history, assigns the durable per-character sequence, and
authorizes every read. Reads are read-only: they do not consume choices or
advance a provider-side cursor.

## Connection

RecapManager sends a GraphQL `POST` to `/graphql`. The full URL is configured by
`STORYPATH_GRAPHQL_URL`; HTTPS is the default for deployed connections and the
local Compose profile may use HTTP.

The request carries these HTTP headers on every page:

| Header | Meaning |
| --- | --- |
| `X-Gateway-Secret` | Shared internal caller credential |
| `X-Account-Manager-Id` | Verified positive AccountManager ID of the caller |

These are transport credentials, not GraphQL arguments. StoryPathManager must
authenticate the internal credential, verify that the requested character is
owned by the asserted account, and return `FORBIDDEN` rather than an empty
history for an unauthorized character.

## Query

```graphql
query GetChoicesAfter($characterId: Int!, $afterSequence: Long!, $pageSize: Int!, $snapshotSequence: Long!) {
  getChoicesAfter(characterId: $characterId, afterSequence: $afterSequence,
                  pageSize: $pageSize, snapshotSequence: $snapshotSequence) {
    characterId accountId snapshotSequence hasMore
    choices { sequence choiceId fromScene toScene description consequence storyWeight }
  }
}
```

| Argument | Meaning |
| --- | --- |
| `characterId` | Positive character ID. |
| `afterSequence` | Exclusive saved checkpoint. `0` means no choices have been summarized. |
| `pageSize` | Positive maximum number of choices in this page; StoryPathManager accepts `1..1000`. |
| `snapshotSequence` | `0` starts a new read and captures the current high-water mark. Later pages echo the first response value. |

The request does not contain a saved summary, voice selection, or consume/acknowledge
instruction.

StoryPathManager also exposes `storyPath` for the character owner’s raw history.
That query uses the caller’s validated JWT (`Authorization: Bearer ...`) and
returns the stored event fields (`eventId`, `sceneId`, `sceneVersion`,
`choiceId`, `choiceLabel`, `beat`, and `destinationSceneId`) without applying
the recap response mapping. It is intended for the owning character identity,
not as a replacement for the AccountManager authorization on `getChoicesAfter`.

## Response and field values

`characterId` equals the request. `accountId` is the owning AccountManager ID
and is returned even when `choices` is empty. `choices` contains only actual
player choices, in strictly ascending sequence order, with at most `pageSize`
entries. `hasMore` is true only when another non-empty page is needed to reach
the same snapshot.

The current SceneManager `player-choice.made` event does not provide scene
labels, consequences, or narrative weights. Therefore the provider uses these
contractual values:

| Response field | Value supplied by StoryPathManager |
| --- | --- |
| `sequence` | Durable journey sequence assigned when the event is recorded. |
| `choiceId` | Positive GraphQL `Int` parsed from the actual choice ID. |
| `fromScene` | `""`; the event has a scene ID but no source scene label. |
| `toScene` | `""`; the event has a destination scene ID but no destination label. |
| `description` | `beat` when non-blank; otherwise `choiceLabel`. Must be non-blank. |
| `consequence` | `""`; no consequence is present in the event. |
| `storyWeight` | `0`; no agreed weight is present in the event. |

If a stored choice ID cannot be represented as a positive GraphQL `Int`, or
both description source fields are blank, the recap query returns
`FAILED_PRECONDITION`. The original raw event remains available through the
JWT-protected `storyPath` query.

## Snapshot and retry rules

1. A new read uses `snapshotSequence=0`; StoryPathManager captures the latest committed sequence.
2. The response includes only `afterSequence < sequence <= snapshotSequence`.
3. Later pages send the last returned sequence as `afterSequence` and echo the captured snapshot.
4. Choices committed after the snapshot are excluded until the next read.
5. A `hasMore=true` page is non-empty and stops before the snapshot. The final page reaches the snapshot exactly.
6. If there are no newer choices, the response is empty with `hasMore=false` and `snapshotSequence=afterSequence`.

Sequences are stable and never reused for another journey event. Repeating a
request against unchanged data returns the same ordered page. History is not
deleted or marked globally consumed, so a failed RecapManager save can retry
the same range.

## Error behavior

| Condition | GraphQL/HTTP result |
| --- | --- |
| Missing or invalid internal credential | HTTP 401 / `UNAUTHENTICATED` |
| Account lacks character ownership | HTTP 403 / `FORBIDDEN` |
| Invalid ID, cursor, or page size | `BAD_USER_INPUT` |
| Stored recap data cannot satisfy the response type | `FAILED_PRECONDITION` |

RecapManager treats timeouts, unavailable responses, malformed responses,
GraphQL errors, and partial data as history retrieval failures. They must never
be converted into an empty successful history.
