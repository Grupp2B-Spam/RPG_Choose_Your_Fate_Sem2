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
