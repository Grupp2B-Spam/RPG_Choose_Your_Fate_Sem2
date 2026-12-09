package dk.ek.gruppe2.storypath;

import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import java.util.List;
import java.util.Map;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Controller;

@Controller
class StoryPathQuery {
    private final ChoiceHistory history;
    private final CharacterOwnership ownership;

    StoryPathQuery(ChoiceHistory history, CharacterOwnership ownership) {
        this.history = history;
        this.ownership = ownership;
    }

    @QueryMapping
    // A player reads history; the deletion saga's service account does not.
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    ChoiceHistory.StoryPathPage storyPath(@AuthenticationPrincipal Jwt caller, @Argument String characterId,
                                        @Argument String afterSequence, @Argument String snapshotSequence,
                                        @Argument int limit) {
        if (caller == null) {
            throw new AccessDeniedException("Access to character history denied");
        }
        ChoiceEvent.requireIdentifier(characterId, "characterId");
        checkPageSize(limit);
        Long snapshot = snapshotSequence == null ? null : parseSequence(snapshotSequence);
        ownership.requireOwner(characterId, caller);
        return history.read(characterId, parseSequence(afterSequence), snapshot, limit);
    }

    @QueryMapping
    // A player reads history; the deletion saga's service account does not.
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    JourneyPage getChoicesAfter(@AuthenticationPrincipal Jwt caller,
                                @Argument int characterId, @Argument long afterSequence,
                                @Argument int pageSize, @Argument long snapshotSequence) {
        if (caller == null) {
            throw new AuthenticationCredentialsNotFoundException("Verified Keycloak token required");
        }
        if (characterId <= 0) {
            throw new IllegalArgumentException("Expected a positive characterId");
        }
        checkPageSize(pageSize);
        // Reuse the same issuer/subject ownership check as the raw history query.
        ownership.requireOwner(Integer.toString(characterId), caller);
        var page = history.read(Integer.toString(characterId), afterSequence, snapshotSequence == 0 ? null : snapshotSequence, pageSize);
        var choices = page.choices().stream().map(StoryPathQuery::recapChoice).toList();
        return new JourneyPage(characterId, caller.getSubject(), page.snapshotSequence(), page.hasMore(), choices);
    }

    private static JourneyChoice recapChoice(ChoiceHistory.PlayerChoice choice) {
        String description = choice.beat().isBlank() ? choice.choiceLabel() : choice.beat();
        if (description.isBlank()) {
            throw new RecapDataException("Choice at sequence " + choice.sequence() + " has no recap description");
        }
        try {
            if (choice.choiceId().matches("[1-9][0-9]{0,9}")) {
                return new JourneyChoice(choice.sequence(), Integer.parseInt(choice.choiceId()),
                        RecapJourneyContract.UNAVAILABLE_SCENE_LABEL,
                        RecapJourneyContract.UNAVAILABLE_SCENE_LABEL,
                        description,
                        RecapJourneyContract.UNAVAILABLE_CONSEQUENCE,
                        RecapJourneyContract.UNAVAILABLE_STORY_WEIGHT);
            }
        } catch (NumberFormatException overflow) {
            // A stored identifier can exceed Recap Manager's GraphQL Int range.
        }
        throw new RecapDataException("Choice at sequence " + choice.sequence() + " requires a positive integer choice ID");
    }

    private static void checkPageSize(int limit) {
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Expected page size between 1 and 1000");
        }
    }

    private static long parseSequence(String cursor) {
        if (!cursor.matches("[0-9]{1,19}")) {
            throw new IllegalArgumentException("Expected a nonnegative decimal sequence");
        }
        return Long.parseLong(cursor);
    }

    @GraphQlExceptionHandler
    GraphQLError forbidden(GraphqlErrorBuilder<?> builder, AccessDeniedException exception) {
        return builder.errorType(ErrorType.FORBIDDEN).message(exception.getMessage())
                .extensions(Map.of("code", "FORBIDDEN")).build();
    }

    @GraphQlExceptionHandler
    GraphQLError unauthenticated(GraphqlErrorBuilder<?> builder, AuthenticationCredentialsNotFoundException exception) {
        return builder.errorType(ErrorType.UNAUTHORIZED).message(exception.getMessage())
                .extensions(Map.of("code", "UNAUTHENTICATED")).build();
    }

    @GraphQlExceptionHandler
    GraphQLError invalidInput(GraphqlErrorBuilder<?> builder, IllegalArgumentException exception) {
        return builder.errorType(ErrorType.BAD_REQUEST).message(exception.getMessage())
                .extensions(Map.of("code", "BAD_USER_INPUT")).build();
    }

    @GraphQlExceptionHandler
    GraphQLError incompatibleChoice(GraphqlErrorBuilder<?> builder, RecapDataException exception) {
        return builder.errorType(ErrorType.BAD_REQUEST).message(exception.getMessage())
                .extensions(Map.of("code", "FAILED_PRECONDITION")).build();
    }

    record JourneyPage(int characterId, String ownerSubject, long snapshotSequence, boolean hasMore,
                       List<JourneyChoice> choices) {}

    record JourneyChoice(long sequence, int choiceId, String fromScene, String toScene, String description,
                         String consequence, int storyWeight) {}

    private static class RecapDataException extends RuntimeException {
        RecapDataException(String message) {
            super(message);
        }
    }
}
