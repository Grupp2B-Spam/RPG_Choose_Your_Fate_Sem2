# Tests ported from the old backend

The existing monolith tests supplied the scenarios below. Their implementations
and assertions were adapted to the current service APIs. Source paths, revisions
and scenario IDs are recorded so the origin and changes can be reviewed.
No dedicated AI/AiTools/recap test suite was found in the old backend's test tree.

Source files and last-changing revisions inspected:

- `choose-your-fate-backend/src/test/java/dk/ek/gruppe2/chooseyourfate/unit/TTSServiceTest.java`
  at `67c04af0be3c9909d4a185f0f58c1e264d9c9af8`.
- `choose-your-fate-backend/src/test/java/dk/ek/gruppe2/chooseyourfate/integration/TTSServiceIT.java`
  at `2b94ff13ece0a9764b08f7549beaedc54fa616fc`.

The source files remain unchanged. The original scenario IDs are retained in code
comments. Seven of the eight cases are ported; the eighth no longer matches the
contract. Tests run automatically in ordinary `verify` and the existing Actions
verification job. They use no paid provider calls or external credentials.

| Source case | Current destination | Adaptation |
| --- | --- | --- |
| Unit TTSP1: null character ID | Recap `unit/AiServiceTest.textToSpeech_ShouldThrowException_WhenCharacterIdIsNull` | Character validation belongs to Recap now. Expect its validation exception and no storage/history/model calls. |
| Unit TTSP1: unknown character ID | Recap `unit/AiServiceTest.textToSpeech_ShouldThrowException_WhenCharacterIdDoesNotExist` | Substitute a StoryPath NOT_FOUND failure at its client boundary; verify it propagates without model calls or summary writes. This is a unit test, not a running StoryPath integration. |
| Integration TTSP2: summary missing | TTS `unit/TTSServiceTest`, null parameter | TTS receives text, not a character ID. Its real text policy rejects missing input without requiring a database. |
| Integration TTSP2: summary empty | TTS `unit/TTSServiceTest`, empty parameter | Same original rejection scenario for empty text, checked independently. |
| Integration TTSP3: summary exists, no audio | TTS `integration/TTSServiceIT.textToSpeech_ShouldGenerateAndStoreAudio_WhenSummaryExistsAndAudioDoesNotExist` | Process queued work; verify READY metadata, exact stored provider bytes and an advanced completion timestamp. |
| Integration TTSP4: cached audio exists, summary missing | Not ported | The old service could read a character's stored blob without its summary. The new API requires text to identify cached audio and owns no character summary. Reintroducing that behavior would violate the current contract. |
| Integration TTSP5: existing audio newer than summary | TTS `integration/TTSServiceIT.textToSpeech_ShouldReuseAudio_WhenAudioIsCurrentForTheSummary` | Same text/settings reuse completed audio with unchanged generation metadata and no new provider call. Preserve existing duplicate-work/fresh-URL assertions in this test. |
| Integration TTSP6: summary newer than audio | TTS `integration/TTSServiceIT.textToSpeech_ShouldGenerateNewAudio_WhenSummaryChanges` | Changed text creates a different content identity and different stored bytes. Keep the old reusable object, rather than overwriting a character-owned blob. |

## Necessary changes to the old assertions

The old integration tests depended on seeded character IDs and a real ElevenLabs
call. Their replacements use an isolated H2 database, actual TTS policy/job/
processor/lookup code, a controllable clock, and substituted provider/object-store
boundaries. They prove integrated business logic, not real MinIO/MySQL connectivity;
the separate live suites cover those connections.

Byte arrays are compared by contents. The old TTSP6 compared `byte[].toString()`,
which identifies the Java array object instead of its audio contents. Time assertions
use a controlled clock, avoiding sleeps and races against `LocalDateTime.now()`.
Success cases have corrected method names: the old TTSP3–TTSP6 names misleadingly
said `ShouldThrowException` even though their assertions expected success.

The existing microservice duplicate/reuse test was moved into the ported TTSP5
case, retaining its assertions and adding the original timestamp/content checks.
The existing null-text assertion moved into TTSP2 rather than being duplicated.
No production behavior was changed to accommodate a legacy test.

See [TTS integration ports](src/test/java/dk/ek/gruppe2/ttsmanager/integration/TTSServiceIT.java),
[TTS unit ports](src/test/java/dk/ek/gruppe2/ttsmanager/unit/TTSServiceTest.java), and
[Recap unit ports](../recapManager/src/test/java/dk/ek/gruppe2/recapmanager/unit/AiServiceTest.java).
