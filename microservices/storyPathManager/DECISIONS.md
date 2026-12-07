# StoryPathManager decisions

## 2026 12 07 Canonical GraphQL provider contract

Status: accepted. The authoritative StoryPathManager provider contract lives in
[`microservices/contracts/STORYPATH_MANAGER_GRAPHQL_CONTRACT.md`](../contracts/STORYPATH_MANAGER_GRAPHQL_CONTRACT.md)
with its matching SDL in [`storypath-manager.graphqls`](../contracts/storypath-manager.graphqls).
The service-local SDL remains a runtime copy because Spring GraphQL loads schemas
from the service classpath.

StoryPathManager continues to expose the existing GraphQL query and internal
gateway-header authentication. No gRPC or protobuf implementation is added.
The contract records the current event limitations rather than inventing fields:
scene labels and consequences are empty strings, story weight is zero, and the
description is `beat` with `choiceLabel` as fallback. These values are centralized
in `RecapJourneyContract` and used by the provider mapping.

The provider rejects recap data that cannot satisfy the GraphQL response type,
including non-positive/non-numeric choice IDs and blank descriptions. The raw
JWT-protected history remains available for such entries. This preserves the
working ingestion model and makes the consumer-facing limitation explicit.

Add a dated entry here when this provider contract changes or is superseded.
