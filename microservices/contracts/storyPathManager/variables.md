"""Positive integer version assigned by SceneManager."""
scalar SceneVersion

type PlayerChoice {
  eventId: ID!
  occurredAt: String!
  characterId: ID!
  sceneId: ID!
  sceneVersion: SceneVersion!
  choiceId: ID!
  choiceLabel: String!
  beat: String!
  destinationSceneId: ID!
}

type Query {
  myStoryPath(limit: Int = 50, offset: Int = 0): [PlayerChoice!]!
}
