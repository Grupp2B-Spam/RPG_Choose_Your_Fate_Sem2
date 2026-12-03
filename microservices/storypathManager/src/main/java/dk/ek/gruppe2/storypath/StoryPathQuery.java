package dk.ek.gruppe2.storypath;

import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import java.util.Map;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Controller;

@Controller
class StoryPathQuery {
    private final ChoiceHistory history;

    StoryPathQuery(ChoiceHistory history) {
        this.history = history;
    }

    @QueryMapping
    ChoiceHistory.StoryPathPage storyPath(@AuthenticationPrincipal Jwt caller, @Argument String characterId,
                                        @Argument String afterSequence, @Argument String snapshotSequence,
                                        @Argument int limit) {
        if (caller == null) {
            throw new AccessDeniedException("Access to character history denied");
        }
        ChoiceEvent.requireIdentifier(characterId, "characterId");
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Expected limit between 1 and 1000");
        }
        Long snapshot = snapshotSequence == null ? null : parseSequence(snapshotSequence);
        return history.read(characterId, caller.getClaimAsString("iss"), caller.getSubject(),
                parseSequence(afterSequence), snapshot, limit);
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
    GraphQLError invalidInput(GraphqlErrorBuilder<?> builder, IllegalArgumentException exception) {
        return builder.errorType(ErrorType.BAD_REQUEST).message(exception.getMessage()).build();
    }
}
