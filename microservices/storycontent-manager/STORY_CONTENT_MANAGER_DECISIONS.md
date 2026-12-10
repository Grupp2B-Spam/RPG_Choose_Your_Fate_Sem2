# StoryContentManager decisions

## 2026-12-04 Build the application inside Docker

Use a Maven/Java 21 build stage and copy its packaged JAR into the existing Java 21
runtime stage. A clean checkout must support Compose builds without a prebuilt
local `target` directory or Maven installation. Match AccountManager's build image
and package command; tests run separately, without starting dependencies during
image building. Runtime configuration and database initialization are unchanged.

## 2026-12-10 Align the scene consumer queue with SceneIndexer

Declare `scene-indexer.scene-changed` and its `.dlq` in StoryContentManager,
matching SceneIndexer's existing queue, binding and listener. Keep the
`storycontent.events` exchange and `scene-content.updated` routing key. This
pre-creates the actual consumer queue before SceneIndexer first starts, rather
than accumulating events in a separate unused queue. Existing broker queues
are not deleted or migrated automatically. The publishing integration test
checks the agreed consumer queue by name independently of the publisher constant.
