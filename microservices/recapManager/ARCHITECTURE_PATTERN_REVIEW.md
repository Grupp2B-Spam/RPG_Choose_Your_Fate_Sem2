# Pattern implementation recommendations

Reviewed 2026-12-02. Scope: RecapManager and TextToSpeechManager, with existing
repository examples noted below. These are recommendations only; no production
pattern changes have been implemented or approved through this review.

## What I recommend for these two services

| Pattern | Where it belongs | Current implementation | Recommended action |
| --- | --- | --- | --- |
| Idempotent operations | Recap: repeated or concurrent requests for the same character and narrative format. | `AiService` returns saved text when there are no new choices. `CharacterPathService` commits summary/checkpoint/outbox together and rejects stale writes. | Keep these safeguards. My first proposed improvement is coordination before model generation when requests overlap: one request generates a given character/format update, while others wait within a limit or retry. This avoids paying for duplicate model calls that optimistic locking only rejects afterward. |
| Idempotent operations | TTS: RabbitMQ redelivery and repeated GraphQL requests for the same text/settings. | `SpeechSpec` identifies content; `JobStore` provides unique jobs and leases; `SpeechProcessor` reuses READY audio and checks for an already uploaded object. | Keep the current implementation. No additional idempotency framework or event-ID table is needed for this generation flow. |
| Commutative handlers | TTS: processing jobs for different content hashes. | Each job updates its own metadata row and immutable MinIO object. | Keep jobs independent so different hashes can run in any order. No new pattern code is needed. Keep Recap journey processing ordered; summarizing choices out of order is unsafe. |
| Snapshot | Recap: saved narrative plus `last_processed_sequence`. | The service loads that pair and combines only newer StoryPath entries, then saves the replacement pair atomically. | Keep the existing design. It already avoids rebuilding the entire narrative. No snapshot framework or extra snapshot store is needed. |
| CQRS | Neither Recap nor TTS currently needs a new CQRS implementation. | Their agreed requests deliberately combine retrieval with generation when needed. | Do not add separate command/query endpoints, read databases or projections here. There is no demonstrated benefit that justifies changing these contracts. |
| Saga | Neither service's recap-to-audio flow. | A saved recap remains useful when optional audio is pending or fails; the outbox and retries handle delivery. | Do not implement a saga. Audio failure should not roll back a valid recap. |
| Tombstone | Neither service has an agreed character/audio deletion flow. | No shared deletion event, retention rule or ownership of shared-audio deletion is defined. | Do not implement tombstones now. Reassess only if a real deletion contract is introduced; never infer that deleting one character permits deleting shared audio. |

## The one new change I would prioritize

**Recap generation coordination**, if overlapping requests or multiple replicas
are expected. The precise location is `AiService.handleRequest`, after the fresh
StoryPath ownership check and before calling the model. Coordinate by character
ID and narrative format across replicas, for example with a short-lived database
lease. After claiming work, re-read the saved checkpoint to avoid generating an
update another request has already committed. Release the claim on completion,
with expiry for crashed workers. Do not hold a database transaction open during
an AI call. Keep the existing optimistic save check as the final protection.

Why this change: two requests can currently read the same checkpoint and both
call the model. Rejecting the second save protects the data but does not recover
the cost of its model call. If generation is guaranteed never to overlap, this
extra coordination is unnecessary. Even coordination cannot guarantee exactly
one provider call across every crash boundary.

Everything else above is either already covered by the current design or does
not justify new implementation. The pattern list is not a checklist to implement.

## Where these patterns already fit elsewhere in the repository

These observations provide system context; they do not propose changes to the
other teams' services.

| Part of the system | Pattern that fits | Concrete evidence / recommendation |
| --- | --- | --- |
| StoryContentManager events -> SceneIndexer -> SceneManager's MongoDB reads | CQRS-style read projection | `SceneIndexListener` updates the scene read model; `SceneController` reads it for scene requests. This is a more useful home for the read/write separation than adding it to Recap/TTS. Keep the existing separation. |
| SceneIndexer's handling of RETIRED scene events | Tombstone | It keeps the scene ID/version with `deleted=true`; SceneManager excludes deleted scenes. Keep that versioned marker so older published content cannot restore a retired scene. |
| SceneIndexer's scene-version update predicate | Idempotency and tolerance of out-of-order delivery | Only a newer version can update the stored scene; repeated/older messages cannot replace it. Preserve this guard rather than requiring broker-wide ordering. |

SceneManager has no TTS integration. StoryPathManager remains an open GraphQL
contract until its service exists. Neither fact calls for adding another pattern.

The [connection inventory](LIVE_CONNECTION_TESTS.md) and
[TTS test guide](../textToSpeechManager/LIVE_CONNECTION_TESTS.md) describe test
coverage separately from these implementation recommendations.
