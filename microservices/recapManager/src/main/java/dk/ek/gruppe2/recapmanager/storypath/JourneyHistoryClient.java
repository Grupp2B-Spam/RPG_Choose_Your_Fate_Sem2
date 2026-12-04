package dk.ek.gruppe2.recapmanager.storypath;

public interface JourneyHistoryClient {
    /** Complete, ordered snapshot of entries newer than the exclusive saved checkpoint. */
    JourneyHistory fetchAfter(int characterId, long afterSequence);
}
