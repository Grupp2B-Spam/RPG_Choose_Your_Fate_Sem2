package dk.ek.gruppe2.accountmanager.deletion;

import java.util.List;
import java.util.UUID;

/**
 * A service that holds some of the account's data.
 *
 * <p>Every call is synchronous, and that is the point: the participant's confirmation is
 * the response. A message bus would need a second message back, with its own correlation
 * and its own way of never arriving, and the orchestrator would have to wait for it
 * anyway. The saga needs request/response; it does not need any particular wire format.
 *
 * <p>All three operations are idempotent and scoped to one saga id. Marking skips rows
 * another saga already holds, and unmarking and purging touch only rows this saga marked,
 * so a retry cannot widen the blast radius and two sagas cannot fight over a row.
 */
interface DeletionParticipant {

    Participant name();

    /**
     * Flag this saga's data as PENDING_DELETION and report what was flagged.
     * The flag is a semantic lock, not a soft delete: it says the row belongs to an
     * unfinished saga, and reads must behave as though the row were gone.
     */
    MarkResult mark(Command command);

    /** Release the lock. The compensating action, and the only one phase 1 needs. */
    void unmark(Command command);

    /** Hard-delete what this saga marked. Phase 2 only, and never compensated. */
    PurgeResult purge(Command command);

    /**
     * @param characterIds empty for an account-scoped mark against CharacterManager, which
     *                     finds its own rows from the subject; filled for every participant
     *                     that is keyed by character rather than by owner.
     */
    record Command(UUID sagaId, String ownerSubject, Integer legacyAccountId, List<Integer> characterIds) {
        public Command {
            characterIds = List.copyOf(characterIds);
        }
    }

    record MarkResult(List<Integer> characterIds, int affectedRows) {
        public MarkResult {
            characterIds = List.copyOf(characterIds);
        }
    }

    record PurgeResult(int affectedRows) {}

    /** A step did not complete. Carries no stack from the remote side, only what to log. */
    class ParticipantException extends RuntimeException {
        ParticipantException(String message) {
            super(message);
        }

        ParticipantException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
