package dk.ek.gruppe2.accountmanager.deletion;

import dk.ek.gruppe2.accountmanager.AccountProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * The account deletion saga, orchestrated from the service that owns the account.
 *
 * <p>Two phases, separated by a grace period, and they are not the same kind of thing.
 *
 * <p><b>Phase 1 runs in seconds and every step is compensatable.</b> Disable the Keycloak
 * user, then ask each participant to flag its rows. If any step fails or times out, walk
 * backwards: unflag what was flagged, re-enable the user, and tell the caller it did not
 * happen. This is the saga.
 *
 * <p><b>Phase 2 runs after the grace period and compensates nothing.</b> By then the
 * deletion is intended, so the only sensible response to a failure is to try again and, if
 * that keeps failing, to make noise. Calling both halves "the saga" would hide the most
 * interesting thing about this one: it is a saga whose purpose is to reach a state that
 * cannot be undone, and the design question is where that line sits.
 */
@Service
class DeletionOrchestrator {
    private static final Logger log = LoggerFactory.getLogger(DeletionOrchestrator.class);

    private final DeletionRepository sagas;
    private final AccountProfileRepository profiles;
    private final IdentityAdmin identities;
    private final Map<Participant, DeletionParticipant> participants;
    private final DeletionProperties properties;
    private final Clock clock;

    DeletionOrchestrator(DeletionRepository sagas, AccountProfileRepository profiles, IdentityAdmin identities,
                         List<DeletionParticipant> participants, DeletionProperties properties, Clock clock) {
        this.sagas = sagas;
        this.profiles = profiles;
        this.identities = identities;
        this.participants = participants.stream()
                .collect(Collectors.toMap(DeletionParticipant::name, Function.identity()));
        this.properties = properties;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- phase 1

    /** Delete the whole account: every character, every path, every recap, the identity. */
    Started requestAccountDeletion(String issuer, String subject) {
        return request(issuer, subject, DeletionSaga.Scope.ACCOUNT, null);
    }

    /**
     * Delete one character.
     *
     * <p>The same machinery at a smaller granularity, and it closes a real hole rather
     * than demonstrating a pattern twice: CharacterManager's own delete is a hard delete
     * that publishes nothing, while StoryPathManager and RecapManager both key data on the
     * character id. Without this, deleting a character orphans its path and its recaps for
     * good. The identity is untouched — the player is not going anywhere.
     */
    Started requestCharacterDeletion(String issuer, String subject, int characterId) {
        return request(issuer, subject, DeletionSaga.Scope.CHARACTER, characterId);
    }

    private Started request(String issuer, String subject, DeletionSaga.Scope scope, Integer characterId) {
        var profile = profiles.ensureProfile(issuer.getBytes(UTF_8), subject.getBytes(UTF_8));
        long accountId = Long.parseLong(profile.accountId());

        // One saga per account at a time. Two orchestrators marking and unmarking the same
        // rows would have the loser release a lock the winner is still relying on.
        sagas.findUnfinished(accountId).ifPresent(running -> {
            throw new DeletionConflictException("A deletion is already running for this account", running);
        });

        Instant now = clock.instant();
        var token = CancellationTokens.issue();
        var saga = new DeletionSaga(UUID.randomUUID(), issuer, subject, accountId, profile.legacyAccountId(),
                scope, characterId, DeletionSaga.State.REQUESTED, now, now, null, 0, null);
        sagas.insert(saga, token.hash());

        runPhaseOne(saga);

        var stored = sagas.find(saga.sagaId()).orElseThrow();
        return new Started(stored.sagaId(), token.value(), stored.purgeDueAt());
    }

    private void runPhaseOne(DeletionSaga saga) {
        // Only an account deletion touches the identity. Deleting one character takes
        // nothing away from the player that signing out would not give back, and locking
        // them out of the game to remove one of their characters would be a strange thing
        // for the system to do.
        if (saga.scope() == DeletionSaga.Scope.ACCOUNT) {
            try {
                identities.disable(saga.subject());
            } catch (RuntimeException failure) {
                // Nothing has been marked, so there is nothing to compensate: fail outright.
                fail(saga, "Could not disable the identity: " + failure.getMessage());
                throw new DeletionFailedException("The account could not be locked for deletion", failure);
            }
            sagas.changeState(saga.sagaId(), DeletionSaga.State.IDENTITY_DISABLED, clock.instant(), null);
        }
        sagas.changeState(saga.sagaId(), DeletionSaga.State.MARKING, clock.instant(), null);

        // CharacterManager first, and not by preference. It is the only participant that
        // can find its rows from the subject; the other two are keyed by character, so its
        // answer is their input. See the decision note on why that is two hops, not one.
        List<Integer> characterIds = saga.characterId() == null ? List.of() : List.of(saga.characterId());

        for (Participant name : Participant.values()) {
            var participant = participant(name);
            try {
                var result = participant.mark(command(saga, characterIds));
                sagas.recordStep(saga.sagaId(), name, Participant.StepState.MARKED, clock.instant(),
                        result.affectedRows() + " rows");
                if (name == Participant.CHARACTER_MANAGER && saga.scope() == DeletionSaga.Scope.ACCOUNT) {
                    characterIds = result.characterIds();
                    sagas.saveCharacters(saga.sagaId(), characterIds);
                }
            } catch (RuntimeException failure) {
                log.warn("Saga {} failed at {}: {}", saga.sagaId(), name, failure.toString());
                sagas.recordStep(saga.sagaId(), name, Participant.StepState.FAILED, clock.instant(),
                        failure.getMessage());
                compensate(saga, DeletionSaga.State.FAILED, name + " refused or could not be reached");
                throw new DeletionFailedException("Deletion was rolled back: " + name
                        + " could not be marked, and nothing was deleted", failure);
            }
        }

        Instant now = clock.instant();
        sagas.markingFinished(saga.sagaId(), now, now.plus(properties.getGracePeriod()));
        log.info("Saga {} marked every participant; purge due at {}", saga.sagaId(),
                now.plus(properties.getGracePeriod()));
    }

    // ------------------------------------------------------------ cancellation

    /**
     * Call the deletion off inside the grace period.
     *
     * <p>Nothing has failed, and every compensation runs anyway. That is the whole value
     * of building it: compensation that is only described is compensation nobody has seen.
     */
    void cancel(UUID sagaId, String presentedToken) {
        var saga = sagas.find(sagaId).orElseThrow(() -> new UnknownSagaException(sagaId));
        if (!CancellationTokens.matches(sagas.cancelTokenHash(sagaId).orElse(null), presentedToken)) {
            // Same answer whether the saga is unknown or the token is wrong: the id is a
            // UUID in a URL, and a different answer would say which guesses were close.
            throw new UnknownSagaException(sagaId);
        }
        if (saga.state() == DeletionSaga.State.CANCELLED) {
            return;
        }
        if (!saga.cancellable()) {
            throw new DeletionConflictException("This deletion can no longer be cancelled", saga);
        }
        compensate(saga, DeletionSaga.State.CANCELLED, "Cancelled by the account holder");
    }

    /**
     * Walk phase 1 backwards.
     *
     * <p>Steps the orchestrator recorded as MARKED are unmarked, in the reverse of the
     * order they ran, and so is the step that FAILED. A step that was never attempted is
     * never undone.
     *
     * <p>Undoing the failed step is the part that is easy to get wrong. A participant that
     * answers with an error may still have committed: the work succeeds and the answer is
     * lost to a timeout, a dropped connection or a response the caller cannot read. Leaving
     * that one alone is how rows stay flagged for a saga that has already given up, with
     * nothing left that knows to release them — the silent half-deleted state the whole
     * state machine exists to prevent. Unmarking is safe to do anyway, because every
     * participant's unmark is scoped to this saga's id: it cannot release a lock that
     * belongs to someone else, and releasing nothing costs one call.
     *
     * <p>A compensation that itself fails does not stop the others. The account should end
     * up as usable as it can be, and what could not be released is recorded per participant
     * rather than thrown away.
     */
    private void compensate(DeletionSaga saga, DeletionSaga.State terminal, String reason) {
        sagas.changeState(saga.sagaId(), DeletionSaga.State.COMPENSATING, clock.instant(), reason);
        var marked = sagas.steps(saga.sagaId()).stream()
                .filter(step -> step.state() == Participant.StepState.MARKED
                        || step.state() == Participant.StepState.FAILED)
                .map(DeletionRepository.Step::participant)
                .sorted(Comparator.comparing(Participant::ordinal).reversed())
                .toList();

        var command = command(saga, storedCharacters(saga));
        var problems = new ArrayList<String>();
        for (Participant name : marked) {
            try {
                participant(name).unmark(command);
                sagas.recordStep(saga.sagaId(), name, Participant.StepState.COMPENSATED, clock.instant(), null);
            } catch (RuntimeException failure) {
                log.error("Saga {} could not compensate {}: {}", saga.sagaId(), name, failure.toString());
                sagas.recordStep(saga.sagaId(), name, Participant.StepState.FAILED, clock.instant(),
                        "compensation failed: " + failure.getMessage());
                problems.add(name + " is still marked");
            }
        }

        if (saga.scope() == DeletionSaga.Scope.ACCOUNT) {
            try {
                identities.enable(saga.subject());
            } catch (RuntimeException failure) {
                log.error("Saga {} could not re-enable the identity: {}", saga.sagaId(), failure.toString());
                problems.add("the identity is still disabled");
            }
        }

        String detail = problems.isEmpty() ? reason : reason + "; " + String.join(", ", problems);
        sagas.changeState(saga.sagaId(), terminal, clock.instant(), detail);
        if (!problems.isEmpty()) {
            // Not a terminal failure of the saga, but someone has to go and look.
            log.error("Saga {} reached {} with unfinished compensation: {}", saga.sagaId(), terminal, detail);
        }
    }

    private void fail(DeletionSaga saga, String reason) {
        sagas.changeState(saga.sagaId(), DeletionSaga.State.FAILED, clock.instant(), reason);
    }

    // ---------------------------------------------------------------- phase 2

    /**
     * Hard-delete everything this saga marked, once the grace period has run out.
     *
     * <p>Forward only. Each participant is asked to delete what it marked, AccountManager
     * deletes its own row and the Keycloak user last, and the receipt is written in the
     * same transaction as that row's removal. A failure leaves the saga where it is so the
     * next sweep retries it; after the configured number of attempts it stops and says so
     * at ERROR, because a half-purged account is the one outcome nobody should discover
     * from a user complaint.
     */
    void purgeDue() {
        Instant now = clock.instant();
        for (DeletionSaga saga : sagas.dueForPurge(now, properties.getBatchSize())) {
            if (saga.purgeAttempts() >= properties.getMaxPurgeAttempts()) {
                sagas.changeState(saga.sagaId(), DeletionSaga.State.PURGE_FAILED, clock.instant(),
                        "Gave up after " + saga.purgeAttempts() + " attempts: " + saga.failureReason());
                log.error("Saga {} could not be purged after {} attempts and is now PURGE_FAILED. "
                        + "Account {} has data marked for deletion that was not deleted.",
                        saga.sagaId(), saga.purgeAttempts(), saga.accountId());
                continue;
            }
            purge(saga);
        }
    }

    private void purge(DeletionSaga saga) {
        sagas.countPurgeAttempt(saga.sagaId());
        sagas.changeState(saga.sagaId(), DeletionSaga.State.PURGING, clock.instant(), null);
        var command = command(saga, storedCharacters(saga));
        var done = new ArrayList<String>();

        try {
            for (Participant name : Participant.values()) {
                var result = participant(name).purge(command);
                sagas.recordStep(saga.sagaId(), name, Participant.StepState.PURGED, clock.instant(),
                        result.affectedRows() + " rows");
                done.add(name.name());
            }
            if (saga.scope() == DeletionSaga.Scope.ACCOUNT) {
                identities.delete(saga.subject());
                done.add("KEYCLOAK");
            }
        } catch (RuntimeException failure) {
            // Left in PURGING on purpose: the sweep picks it up again, and every step is
            // idempotent, so a retry re-runs the ones that already succeeded harmlessly.
            log.error("Saga {} failed during purge and will be retried: {}", saga.sagaId(), failure.toString());
            sagas.changeState(saga.sagaId(), DeletionSaga.State.PURGING, clock.instant(), failure.getMessage());
            return;
        }

        sagas.completeAndWriteReceipt(saga, clock.instant(), String.join(",", done));
        log.info("Saga {} completed; receipt written for account {}", saga.sagaId(), saga.accountId());
    }

    /**
     * Force a conclusion on sagas that stopped moving.
     *
     * <p>Phase 1 runs inside the request that asked for it, so a restart mid-flight leaves
     * participants marked with nobody to unmark them. Without this sweep that account is
     * locked out indefinitely and the only symptom is a row nobody reads.
     */
    void recoverStalled() {
        Instant cutoff = clock.instant().minus(properties.getStallTimeout());
        for (DeletionSaga saga : sagas.stalled(cutoff, properties.getBatchSize())) {
            log.warn("Saga {} has been {} since {}; compensating it", saga.sagaId(), saga.state(),
                    saga.stateChangedAt());
            compensate(saga, DeletionSaga.State.FAILED,
                    "Abandoned in " + saga.state() + " and rolled back by the recovery sweep");
        }
    }

    // ----------------------------------------------------------------- reading

    Optional<Status> status(UUID sagaId) {
        return sagas.find(sagaId).map(this::toStatus);
    }

    List<Status> statusForAccount(String issuer, String subject) {
        return profiles.find(issuer.getBytes(UTF_8), subject.getBytes(UTF_8))
                .map(profile -> sagas.findForAccount(Long.parseLong(profile.accountId())).stream()
                        .map(this::toStatus).toList())
                .orElseGet(List::of);
    }

    Optional<DeletionRepository.Receipt> receipt(UUID sagaId) {
        return sagas.receipt(sagaId);
    }

    private Status toStatus(DeletionSaga saga) {
        return new Status(saga.sagaId(), saga.scope().name(), saga.characterId(), saga.state().name(),
                saga.state().isTerminal(), saga.cancellable(), saga.requestedAt(), saga.purgeDueAt(),
                saga.failureReason(), sagas.steps(saga.sagaId()).stream()
                        .collect(Collectors.toMap(step -> step.participant().name(), step -> step.state().name())));
    }

    // ------------------------------------------------------------------ shared

    private DeletionParticipant participant(Participant name) {
        var participant = participants.get(name);
        if (participant == null) {
            throw new IllegalStateException("No client configured for participant " + name);
        }
        return participant;
    }

    private List<Integer> storedCharacters(DeletionSaga saga) {
        if (saga.scope() == DeletionSaga.Scope.CHARACTER) {
            return saga.characterId() == null ? List.of() : List.of(saga.characterId());
        }
        return sagas.characters(saga.sagaId());
    }

    private DeletionParticipant.Command command(DeletionSaga saga, List<Integer> characterIds) {
        return new DeletionParticipant.Command(saga.sagaId(), saga.subject(), saga.legacyAccountId(), characterIds);
    }

    record Started(UUID sagaId, String cancellationToken, Instant purgeDueAt) {}

    record Status(UUID sagaId, String scope, Integer characterId, String state, boolean terminal,
                  boolean cancellable, Instant requestedAt, Instant purgeDueAt, String failureReason,
                  Map<String, String> participants) {}

    static class DeletionFailedException extends RuntimeException {
        DeletionFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static class DeletionConflictException extends RuntimeException {
        private final transient DeletionSaga saga;

        DeletionConflictException(String message, DeletionSaga saga) {
            super(message);
            this.saga = saga;
        }

        DeletionSaga saga() {
            return saga;
        }
    }

    static class UnknownSagaException extends RuntimeException {
        UnknownSagaException(UUID sagaId) {
            super("No cancellable deletion matches " + sagaId);
        }
    }
}
