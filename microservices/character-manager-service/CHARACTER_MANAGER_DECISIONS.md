# CharacterManager decisions

## 2026-12-04 Build the application inside Docker

Use a Maven/Java 21 build stage and copy its packaged JAR into the existing Java 21
runtime stage. A clean checkout must support Compose builds without a prebuilt
local `target` directory or Maven installation. Match AccountManager's build image
and package command; tests run separately, without starting dependencies during
image building. Runtime configuration and database migrations are unchanged.

## 2026-12-04 Retry Character vault at 384 MiB

At the user's request, lower only Character vault's memory cap from 448 to
384 MiB while retaining the 64 MiB InnoDB buffer pool and root startup stages.
The preceding prod initialization at 448 MiB recorded an OOM kill. Lowering the
cap is an experiment, not an established remedy: it limits the container's
allowed memory rather than guaranteeing a reduction in its memory requirements.
Validate startup locally and preserve the existing database volume.

## 2026-12-04 Restore Character vault to 512 MiB

The user reported that the 384 MiB trial also failed and requested a higher cap.
Restore only Character vault to the previously working 512 MiB limit. Keep the
64 MiB InnoDB buffer pool, root startup stages and other container limits unchanged.
Compose validation does not establish successful startup; retry locally while
preserving the existing database volume.

## 2026-12-07 Join the account deletion saga, and stop deleting characters alone

CharacterManager takes part in the account deletion saga orchestrated by
AccountManager. `character_avatar` gains `deletion_state` and `deletion_saga_id`,
and three internal endpoints — `/internal/deletion/{mark,unmark,purge}` — flag,
release and finally delete the rows one saga holds. They are synchronous and
idempotent, and the response is the confirmation: there is no message back.

`deletion_saga_id` is what makes the flag a lock rather than a flag. Only the saga
that set it may clear the row or delete it, so two deletions cannot take each
other's characters and a retried step cannot widen what it touches. The endpoints
require the realm role `ACCOUNT_DELETION`, which AccountManager's service account
holds and no player token carries.

Flagged characters are hidden by `@SQLRestriction` on the entity rather than by a
condition on each query. Five places reach a character — listing, loading by id,
and the ownership joins the inventory, equipment and details lookups make — and a
rule that must be remembered in five places will be forgotten in the sixth. The
deletion endpoints use native SQL, which the restriction does not apply to.

The child tables need no flag of their own: every one of them already cascades
from `character_avatar`, so a hidden character takes its details, inventory,
equipment and quests out of sight with it, and a purged one takes them with it for
good. Those cascades were only in the migration; they are now also declared on the
mappings with `@OnDelete`, so a generated schema behaves like the real one.

`DELETE /characters/{id}` now refuses with 409. It used to delete the row and
publish nothing, while StoryPathManager and RecapManager both key their data on
the character id — so every character deleted that way left its choice history and
its recaps behind, orphaned permanently and silently. Deleting a character is a
distributed operation whether or not it is written as one. Nothing in the
repository called the endpoint, so refusing breaks no caller; the alternative,
removing it, would have let a caller still using it fail without being told why.

Tests run on H2 with the schema generated from the entities, so the flag and the
read filtering can be checked without Docker. The MySQL migration itself is still
only exercised by the Testcontainers tests.
