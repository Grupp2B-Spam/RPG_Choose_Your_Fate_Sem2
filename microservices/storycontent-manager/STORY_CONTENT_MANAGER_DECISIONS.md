# StoryContentManager decisions

## 2026-12-04 Build the application inside Docker

Use a Maven/Java 21 build stage and copy its packaged JAR into the existing Java 21
runtime stage. A clean checkout must support Compose builds without a prebuilt
local `target` directory or Maven installation. Match AccountManager's build image
and package command; tests run separately, without starting dependencies during
image building. Runtime configuration and database initialization are unchanged.
