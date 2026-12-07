package dk.ek.gruppe2.accountmanager.deletion;

import java.time.Instant;
import java.util.UUID;

/**
 * One run of the deletion saga, as it is stored.
 *
 * <p>The state is persisted rather than held in memory because the interesting failure is
 * not a participant saying no — it is this process disappearing between two steps. A saga
 * that only existed in a field would leave every participant marked and nobody to unmark
 * them, which is the "stuck in PENDING forever" outcome the design exists to avoid.
 */
record DeletionSaga(UUID sagaId, String issuer, String subject, long accountId, Integer legacyAccountId,
                    Scope scope, Integer characterId, State state, Instant requestedAt, Instant stateChangedAt,
                    Instant purgeDueAt, int purgeAttempts, String failureReason) {

    /** What the saga covers. The machinery is the same; only the reach differs. */
    enum Scope { ACCOUNT, CHARACTER }

    enum State {
        /** Written before anything external is touched, so a crash leaves a trace. */
        REQUESTED,
        /** Phase 1, first step: the Keycloak user can no longer sign in. */
        IDENTITY_DISABLED,
        /** Phase 1, in flight: at least one participant has been asked to mark. */
        MARKING,
        /** Phase 1 complete. The grace period runs from here and cancellation is possible. */
        MARKED,
        /** Phase 2, in flight. Past the point of no return: no compensation from here. */
        PURGING,
        /** Undoing phase 1, either because a step failed or because the user cancelled. */
        COMPENSATING,

        // Terminal states. Every saga must reach one of these, and a sweep forces the
        // issue for any that stall, because an unattended PENDING row is invisible damage.

        /** The deletion ran to the end. Only the receipt remains. */
        COMPLETED,
        /** The user cancelled inside the grace period; every participant was unmarked. */
        CANCELLED,
        /** Phase 1 failed and was compensated. The account is usable again. */
        FAILED,
        /** Phase 2 exhausted its retries. Loud on purpose: data is half gone. */
        PURGE_FAILED;

        boolean isTerminal() {
            return this == COMPLETED || this == CANCELLED || this == FAILED || this == PURGE_FAILED;
        }
    }

    /** True while the user could still call the saga off. */
    boolean cancellable() {
        return state == State.MARKED;
    }
}
