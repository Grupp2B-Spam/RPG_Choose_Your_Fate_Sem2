package dk.ek.gruppe2.accountmanager.deletion;

/**
 * The services that hold a player's personal data.
 *
 * <p>The order is the order phase 1 runs in, and it is load-bearing: CharacterManager is
 * the only participant that can find its rows from the Keycloak subject alone, and the
 * other two take the character ids it reports as their input.
 *
 * <p>TextToSpeechManager is deliberately absent. Its audio is content-addressed and shared
 * between players, so deleting one person's file would pull it out from under another.
 * Nothing in it references a player.
 */
enum Participant {
    CHARACTER_MANAGER,
    STORY_PATH_MANAGER,
    RECAP_MANAGER;

    /** What the orchestrator believes this participant has done for one saga. */
    enum StepState { PENDING, MARKED, PURGED, COMPENSATED, FAILED }
}
