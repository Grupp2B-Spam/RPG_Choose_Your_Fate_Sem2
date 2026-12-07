# StoryPathManager GraphQL contract

Status: accepted and implemented. This is the canonical provider contract for
StoryPathManager. The matching SDL is in [storypath-manager.graphqls](../contracts/storypath-manager.graphqls).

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
| `Authorization` | `Bearer <Keycloak access token>`, forwarded unchanged after Recap validates it |

StoryPathManager independently validates the signature through the configured
Keycloak JWKS endpoint, issuer, expiration/not-before, subject and API audience.
It requires USER or ADMIN roles from the configured realm/client role source.
Both queries authorize against the same trusted `(character_id, issuer, subject)`
binding. A role does not bypass ownership. Legacy gateway/account headers do not
authenticate a request and cannot override the verified token identity.

The browser holds AccountManager's HttpOnly session cookie. The gateway obtains
the server-held Keycloak token; Recap validates and forwards that token. Neither
service performs login or infers ownership from a numeric AccountManager ID.

## Query

```graphql
query GetChoicesAfter($characterId: Int!, $afterSequence: Long!, $pageSize: Int!, $snapshotSequence: Long!) {
  getChoicesAfter(characterId: $characterId, afterSequence: $afterSequence,
                  pageSize: $pageSize, snapshotSequence: $snapshotSequence) {
    characterId ownerSubject snapshotSequence hasMore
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
the recap response mapping. Both queries use the same verified Keycloak identity
and ownership check; they differ only in their arguments and response shape.

## Response and field values

`characterId` equals the request. `ownerSubject` is the exact verified Keycloak
`sub` whose issuer/subject binding owns the character. It is returned even when
`choices` is empty. Recap checks it against its caller's validated subject. `choices` contains only actual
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
| Missing, invalid or expired Keycloak token | HTTP 401 |
| Valid token without USER/ADMIN permission | HTTP 403 |
| Token issuer/subject does not own the character | GraphQL `FORBIDDEN` (HTTP 200 envelope) |
| Invalid ID, cursor, or page size | `BAD_USER_INPUT` |
| Stored recap data cannot satisfy the response type | `FAILED_PRECONDITION` |

RecapManager treats timeouts, unavailable responses, malformed responses,
GraphQL errors, and partial data as history retrieval failures. They must never
be converted into an empty successful history.

## 2026-12-07 ownership contract correction

This replaces the former shared-secret/numeric account authorization on the recap
query. The canonical and service SDLs now return `ownerSubject`, matching Recap's
existing consumer. Query arguments, ordered history, cursor precision and snapshot
semantics are unchanged. Existing MySQL migrations are not rewritten: legacy
numeric-only ownership rows remain unreadable until a trusted operator provides
verified issuer/subject values. History is preserved and IDs are never guessed.
