package dk.ek.gruppe2.recapmanager.security;

/** Checks the local association accepted from a fresh, authorized StoryPath response. */
@FunctionalInterface
public interface CharacterAccessChecker {
    boolean canAccess(Integer characterId, String subject);
}
