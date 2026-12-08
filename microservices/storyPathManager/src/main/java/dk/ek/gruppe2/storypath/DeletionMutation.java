package dk.ek.gruppe2.storypath;

import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;

/**
 * StoryPathManager's three steps in the account deletion saga.
 *
 * <p>Mutations on the existing schema rather than a new REST endpoint, because this
 * service serves GraphQL and nothing else, and one feature is a poor reason for it to
 * start serving two shapes of contract. The orchestrator holds the adapter; it does not
 * care which wire format answers.
 *
 * <p>Synchronous and idempotent. The response is the confirmation — there is no second
 * message back, and a step that did not answer did not happen.
 *
 * <p>{@code ACCOUNT_DELETION} is a realm role held only by AccountManager's service
 * account. The player tokens that reach the queries carry USER or ADMIN and cannot
 * reach these.
 */
@Controller
class DeletionMutation {
    private final JourneyDeletion deletion;

    DeletionMutation(JourneyDeletion deletion) {
        this.deletion = deletion;
    }

    @MutationMapping
    @PreAuthorize("hasRole('ACCOUNT_DELETION')")
    DeletionResult markForDeletion(@Argument DeletionCommand input) {
        var command = input.validated();
        int affected = deletion.mark(command.sagaId(), command.characterIds());
        return new DeletionResult(command.sagaId(), affected, deletion.markedCharacterIds(command.sagaId()));
    }

    @MutationMapping
    @PreAuthorize("hasRole('ACCOUNT_DELETION')")
    DeletionResult unmarkForDeletion(@Argument DeletionCommand input) {
        var command = input.validated();
        return new DeletionResult(command.sagaId(), deletion.unmark(command.sagaId()), List.of());
    }

    @MutationMapping
    @PreAuthorize("hasRole('ACCOUNT_DELETION')")
    DeletionResult purgeDeleted(@Argument DeletionCommand input) {
        var command = input.validated();
        return new DeletionResult(command.sagaId(), deletion.purge(command.sagaId()), List.of());
    }

    @GraphQlExceptionHandler
    GraphQLError invalidInput(GraphqlErrorBuilder<?> builder, IllegalArgumentException exception) {
        return builder.errorType(ErrorType.BAD_REQUEST).message(exception.getMessage())
                .extensions(Map.of("code", "BAD_USER_INPUT")).build();
    }

    /**
     * @param ownerSubject carried for the participants that can use it. StoryPathManager
     *                     cannot: see {@link JourneyDeletion}. It is kept in the command
     *                     so the orchestrator has one shape to send to all three.
     */
    record DeletionCommand(String sagaId, String ownerSubject, Integer legacyAccountId, List<String> characterIds) {

        DeletionCommand validated() {
            // The saga id becomes a lock value, so an arbitrary string would let a caller
            // invent a lock that nothing else knows how to clear.
            UUID.fromString(sagaId);
            if (ownerSubject == null || ownerSubject.isBlank()) {
                throw new IllegalArgumentException("Expected an ownerSubject");
            }
            List<String> ids = characterIds == null ? List.of() : characterIds;
            ids.forEach(id -> ChoiceEvent.requireIdentifier(id, "characterId"));
            return new DeletionCommand(sagaId, ownerSubject, legacyAccountId, List.copyOf(ids));
        }
    }

    record DeletionResult(String sagaId, int affectedRows, List<String> characterIds) {}
}
