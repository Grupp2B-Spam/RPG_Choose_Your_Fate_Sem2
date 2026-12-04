package dk.ek.gruppe2.recapmanager.storypath;

import java.util.List;

/** StoryPath's character/Keycloak subject association and complete incremental journey snapshot. */
public record JourneyHistory(int characterId, String ownerSubject, List<JourneyChoice> choices) {
    public JourneyHistory {
        if (characterId <= 0 || !dk.ek.gruppe2.recapmanager.security.GatewayIdentity.validOwnerSubject(ownerSubject)) {
            throw new IllegalArgumentException("StoryPath character and Keycloak subjects are required");
        }
        choices = List.copyOf(choices);
    }
}
