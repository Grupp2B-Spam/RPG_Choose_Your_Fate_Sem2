package dk.ek.gruppe2.storypath;

/**
 * Response values required by the canonical
 * {@code microservices/contracts/STORYPATH_MANAGER_GRAPHQL_CONTRACT.md}.
 *
 * The current player-choice event has IDs but no scene labels, consequence, or
 * narrative weight, so these values are part of the provider contract rather
 * than ad-hoc defaults at the GraphQL boundary.
 */
final class RecapJourneyContract {
    static final String UNAVAILABLE_SCENE_LABEL = "";
    static final String UNAVAILABLE_CONSEQUENCE = "";
    static final int UNAVAILABLE_STORY_WEIGHT = 0;

    private RecapJourneyContract() {}
}
