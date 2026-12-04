package dk.ek.gruppe2.recapmanager.storypath;

import java.util.List;

/** StoryPath's character/account association and complete incremental journey snapshot. */
public record JourneyHistory(int characterId, String accountId, List<JourneyChoice> choices) {
    public JourneyHistory {
        if (characterId <= 0 || accountId == null || !accountId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new IllegalArgumentException("StoryPath character and AccountManager IDs are required");
        }
        choices = List.copyOf(choices);
    }
}
