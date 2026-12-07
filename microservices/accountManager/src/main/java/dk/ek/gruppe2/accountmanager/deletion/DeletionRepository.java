package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Where the saga's state lives between steps.
 *
 * <p>Timestamps are converted to UTC on the way in and read back as UTC on the way out.
 * MySQL's {@code DATETIME} carries no zone, and the alternative — trusting the session
 * timezone to be the same in the service, in the test and in the container — is a bug
 * that only shows up when the grace period is thirty days rather than thirty seconds.
 */
@Repository
class DeletionRepository {
    private final JdbcClient db;

    DeletionRepository(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    void insert(DeletionSaga saga, byte[] cancelTokenHash) {
        db.sql("""
                INSERT INTO account_deletion (saga_id, oidc_issuer, oidc_subject, account_id, legacy_account_id,
                    scope, character_id, state, requested_at, state_changed_at, cancel_token_hash)
                VALUES (:sagaId, :issuer, :subject, :accountId, :legacyAccountId,
                    :scope, :characterId, :state, :requestedAt, :requestedAt, :cancelTokenHash)
                """)
                .param("sagaId", saga.sagaId().toString())
                .param("issuer", saga.issuer().getBytes(UTF_8))
                .param("subject", saga.subject().getBytes(UTF_8))
                .param("accountId", saga.accountId())
                .param("legacyAccountId", saga.legacyAccountId())
                .param("scope", saga.scope().name())
                .param("characterId", saga.characterId())
                .param("state", saga.state().name())
                .param("requestedAt", utc(saga.requestedAt()))
                .param("cancelTokenHash", cancelTokenHash)
                .update();
    }

    Optional<DeletionSaga> find(UUID sagaId) {
        return db.sql("SELECT * FROM account_deletion WHERE saga_id = :sagaId")
                .param("sagaId", sagaId.toString())
                .query(DeletionRepository::toSaga)
                .optional();
    }

    /** The cancellation token's hash, read only to compare against a presented token. */
    Optional<byte[]> cancelTokenHash(UUID sagaId) {
        return db.sql("SELECT cancel_token_hash FROM account_deletion WHERE saga_id = :sagaId")
                .param("sagaId", sagaId.toString())
                .query((row, index) -> row.getBytes("cancel_token_hash"))
                .optional();
    }

    /**
     * A saga that has not finished for this account. One at a time: a second request while
     * the first is mid-flight would have two orchestrators marking and unmarking the same
     * rows, and the loser would unmark data the winner still needs marked.
     */
    Optional<DeletionSaga> findUnfinished(long accountId) {
        return db.sql("""
                SELECT * FROM account_deletion
                WHERE account_id = :accountId AND state NOT IN ('COMPLETED', 'CANCELLED', 'FAILED', 'PURGE_FAILED')
                ORDER BY requested_at DESC LIMIT 1
                """)
                .param("accountId", accountId)
                .query(DeletionRepository::toSaga)
                .optional();
    }

    List<DeletionSaga> findForAccount(long accountId) {
        return db.sql("SELECT * FROM account_deletion WHERE account_id = :accountId ORDER BY requested_at DESC")
                .param("accountId", accountId)
                .query(DeletionRepository::toSaga)
                .list();
    }

    @Transactional
    void changeState(UUID sagaId, DeletionSaga.State state, Instant now, String failureReason) {
        db.sql("""
                UPDATE account_deletion
                SET state = :state, state_changed_at = :now, failure_reason = :reason
                WHERE saga_id = :sagaId
                """)
                .param("state", state.name())
                .param("now", utc(now))
                .param("reason", failureReason == null ? null : truncate(failureReason))
                .param("sagaId", sagaId.toString())
                .update();
    }

    /** Phase 1 is done: start the clock on the grace period. */
    @Transactional
    void markingFinished(UUID sagaId, Instant now, Instant purgeDueAt) {
        db.sql("""
                UPDATE account_deletion
                SET state = 'MARKED', state_changed_at = :now, purge_due_at = :due, failure_reason = NULL
                WHERE saga_id = :sagaId
                """)
                .param("now", utc(now))
                .param("due", utc(purgeDueAt))
                .param("sagaId", sagaId.toString())
                .update();
    }

    @Transactional
    void recordStep(UUID sagaId, Participant participant, Participant.StepState state, Instant now, String detail) {
        db.sql("""
                INSERT INTO account_deletion_step (saga_id, participant, state, changed_at, detail)
                VALUES (:sagaId, :participant, :state, :now, :detail)
                ON DUPLICATE KEY UPDATE state = :state, changed_at = :now, detail = :detail
                """)
                .param("sagaId", sagaId.toString())
                .param("participant", participant.name())
                .param("state", state.name())
                .param("now", utc(now))
                .param("detail", detail == null ? null : truncate(detail))
                .update();
    }

    List<Step> steps(UUID sagaId) {
        return db.sql("SELECT participant, state, detail FROM account_deletion_step WHERE saga_id = :sagaId")
                .param("sagaId", sagaId.toString())
                .query((row, index) -> new Step(Participant.valueOf(row.getString("participant")),
                        Participant.StepState.valueOf(row.getString("state")), row.getString("detail")))
                .list();
    }

    @Transactional
    void saveCharacters(UUID sagaId, List<Integer> characterIds) {
        for (Integer characterId : characterIds) {
            db.sql("""
                    INSERT INTO account_deletion_character (saga_id, character_id) VALUES (:sagaId, :characterId)
                    ON DUPLICATE KEY UPDATE character_id = character_id
                    """)
                    .param("sagaId", sagaId.toString())
                    .param("characterId", characterId)
                    .update();
        }
    }

    List<Integer> characters(UUID sagaId) {
        return db.sql("SELECT character_id FROM account_deletion_character WHERE saga_id = :sagaId ORDER BY character_id")
                .param("sagaId", sagaId.toString())
                .query(Integer.class)
                .list();
    }

    /** Sagas whose grace period has run out. */
    List<DeletionSaga> dueForPurge(Instant now, int limit) {
        return db.sql("""
                SELECT * FROM account_deletion
                WHERE state IN ('MARKED', 'PURGING') AND purge_due_at IS NOT NULL AND purge_due_at <= :now
                ORDER BY purge_due_at LIMIT :limit
                """)
                .param("now", utc(now))
                .param("limit", limit)
                .query(DeletionRepository::toSaga)
                .list();
    }

    /**
     * Sagas that stopped moving mid phase 1. The process that was driving them is gone;
     * without this sweep their participants stay marked and their owner stays locked out.
     */
    List<DeletionSaga> stalled(Instant before, int limit) {
        return db.sql("""
                SELECT * FROM account_deletion
                WHERE state IN ('REQUESTED', 'IDENTITY_DISABLED', 'MARKING', 'COMPENSATING')
                  AND state_changed_at <= :before
                ORDER BY state_changed_at LIMIT :limit
                """)
                .param("before", utc(before))
                .param("limit", limit)
                .query(DeletionRepository::toSaga)
                .list();
    }

    @Transactional
    void countPurgeAttempt(UUID sagaId) {
        db.sql("UPDATE account_deletion SET purge_attempts = purge_attempts + 1 WHERE saga_id = :sagaId")
                .param("sagaId", sagaId.toString())
                .update();
    }

    /**
     * The tombstone. Written in the same transaction that removes the profile, so the
     * proof and the deletion cannot come apart.
     */
    @Transactional
    void completeAndWriteReceipt(DeletionSaga saga, Instant completedAt, String participants) {
        db.sql("""
                INSERT INTO account_deletion_receipt (saga_id, account_id, scope, character_id,
                    requested_at, completed_at, participants)
                VALUES (:sagaId, :accountId, :scope, :characterId, :requestedAt, :completedAt, :participants)
                ON DUPLICATE KEY UPDATE completed_at = :completedAt
                """)
                .param("sagaId", saga.sagaId().toString())
                .param("accountId", saga.accountId())
                .param("scope", saga.scope().name())
                .param("characterId", saga.characterId())
                .param("requestedAt", utc(saga.requestedAt()))
                .param("completedAt", utc(completedAt))
                .param("participants", participants)
                .update();

        if (saga.scope() == DeletionSaga.Scope.ACCOUNT) {
            // The profile row is the last personal data AccountManager holds. The saga row
            // keeps issuer and subject, so it goes too; the receipt is what survives.
            db.sql("DELETE FROM account_profile WHERE account_id = :accountId")
                    .param("accountId", saga.accountId())
                    .update();
        }

        db.sql("""
                UPDATE account_deletion
                SET state = 'COMPLETED', state_changed_at = :now, oidc_issuer = :blank, oidc_subject = :blank,
                    cancel_token_hash = NULL, failure_reason = NULL
                WHERE saga_id = :sagaId
                """)
                .param("now", utc(completedAt))
                .param("blank", new byte[0])
                .param("sagaId", saga.sagaId().toString())
                .update();
    }

    Optional<Receipt> receipt(UUID sagaId) {
        return db.sql("SELECT * FROM account_deletion_receipt WHERE saga_id = :sagaId")
                .param("sagaId", sagaId.toString())
                .query((row, index) -> new Receipt(UUID.fromString(row.getString("saga_id")),
                        row.getLong("account_id"), row.getString("scope"),
                        row.getObject("character_id", Integer.class),
                        instant(row.getObject("requested_at", LocalDateTime.class)),
                        instant(row.getObject("completed_at", LocalDateTime.class)),
                        row.getString("participants")))
                .optional();
    }

    private static DeletionSaga toSaga(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        byte[] issuer = row.getBytes("oidc_issuer");
        byte[] subject = row.getBytes("oidc_subject");
        return new DeletionSaga(
                UUID.fromString(row.getString("saga_id")),
                issuer == null ? "" : new String(issuer, UTF_8),
                subject == null ? "" : new String(subject, UTF_8),
                row.getLong("account_id"),
                row.getObject("legacy_account_id", Integer.class),
                DeletionSaga.Scope.valueOf(row.getString("scope")),
                row.getObject("character_id", Integer.class),
                DeletionSaga.State.valueOf(row.getString("state")),
                instant(row.getObject("requested_at", LocalDateTime.class)),
                instant(row.getObject("state_changed_at", LocalDateTime.class)),
                instant(row.getObject("purge_due_at", LocalDateTime.class)),
                row.getInt("purge_attempts"),
                row.getString("failure_reason"));
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static String truncate(String value) {
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    record Step(Participant participant, Participant.StepState state, String detail) {}

    record Receipt(UUID sagaId, long accountId, String scope, Integer characterId,
                   Instant requestedAt, Instant completedAt, String participants) {}
}
