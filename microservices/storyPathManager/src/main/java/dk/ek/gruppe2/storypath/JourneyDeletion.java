package dk.ek.gruppe2.storypath;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The three steps StoryPathManager contributes to the account deletion saga.
 *
 * <p>Keyed by character, because there is nothing else to key it by. {@code
 * character_owner} holds an issuer and subject and a pre-Keycloak numeric account id, and
 * no production code writes either of them — so a step keyed on the account would match
 * nothing, return success and leave the choice history behind, which is a worse failure
 * than refusing outright. The character ids come from CharacterManager, which is the only
 * participant that can find a player's rows on its own.
 *
 * <p>Every statement is scoped to one saga id, so a retry cannot widen what it touches and
 * two sagas cannot release each other's rows.
 */
@Service
class JourneyDeletion {
    private final JdbcClient db;

    JourneyDeletion(JdbcClient db) {
        this.db = db;
    }

    /**
     * Take the lock on each named character.
     *
     * <p>A character with no choices yet has no {@code character_journey} row, so one is
     * created to hold the lock. Without it the saga would have nothing to mark, nothing to
     * purge, and no way to tell "this character has no history" from "this character was
     * never asked about" — and a first choice arriving later would land in a history that
     * was supposed to be going away.
     */
    @Transactional
    public int mark(String sagaId, List<String> characterIds) {
        for (String characterId : characterIds) {
            db.sql("""
                    INSERT INTO character_journey (character_id, last_sequence, deletion_state, deletion_saga_id)
                    VALUES (:character, 0, 'PENDING_DELETION', :sagaId)
                    ON DUPLICATE KEY UPDATE
                        deletion_state = CASE WHEN deletion_saga_id IS NULL OR deletion_saga_id = :sagaId
                                              THEN 'PENDING_DELETION' ELSE deletion_state END,
                        deletion_saga_id = CASE WHEN deletion_saga_id IS NULL OR deletion_saga_id = :sagaId
                                                THEN :sagaId ELSE deletion_saga_id END
                    """)
                    .param("character", characterId)
                    .param("sagaId", sagaId)
                    .update();
        }
        // How many characters this saga now holds, rather than the sum of the driver's
        // update counts: an upsert reports two for a row it changed, and a step that
        // claims to have touched twice as many rows as exist is worse than no number.
        return markedCharacterIds(sagaId).size();
    }

    /** The compensating action: give back exactly what this saga took. */
    @Transactional
    public int unmark(String sagaId) {
        return db.sql("""
                UPDATE character_journey
                SET deletion_state = 'ACTIVE', deletion_saga_id = NULL
                WHERE deletion_saga_id = :sagaId
                """)
                .param("sagaId", sagaId)
                .update();
    }

    /**
     * Phase 2, in the order the foreign keys allow.
     *
     * <p>{@code player_choice} references {@code character_journey} without a cascade, so
     * the choices go first. {@code character_owner} is removed in the same breath: it maps
     * a character to a Keycloak subject, which is personal data whether or not anything
     * currently writes it.
     */
    @Transactional
    public int purge(String sagaId) {
        var marked = markedCharacterIds(sagaId);
        if (marked.isEmpty()) {
            return 0;
        }
        int removed = db.sql("DELETE FROM player_choice WHERE character_id IN (:characters)")
                .param("characters", marked)
                .update();
        removed += db.sql("DELETE FROM character_owner WHERE character_id IN (:characters)")
                .param("characters", marked)
                .update();
        removed += db.sql("DELETE FROM character_journey WHERE deletion_saga_id = :sagaId")
                .param("sagaId", sagaId)
                .update();
        return removed;
    }

    List<String> markedCharacterIds(String sagaId) {
        return db.sql("""
                SELECT character_id FROM character_journey
                WHERE deletion_saga_id = :sagaId ORDER BY character_id
                """)
                .param("sagaId", sagaId)
                .query(String.class)
                .list();
    }

    /** True while the character belongs to a deletion that has not finished. */
    boolean isPending(String characterId) {
        return db.sql("""
                SELECT 1 FROM character_journey
                WHERE character_id = :character AND deletion_state = 'PENDING_DELETION'
                """)
                .param("character", characterId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }
}
