package dk.ek.gruppe2.chooseyourfate.deletion;

import dk.ek.gruppe2.chooseyourfate.model.CharacterAvatar;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * The saga's view of the character table, which is the only one that can see flagged rows.
 *
 * <p>Every statement is native SQL, and that is the point rather than a preference:
 * {@code CharacterAvatar} carries a restriction that hides flagged rows from JPQL, so the
 * deletion steps have to go round it. Writing them in JPQL would compile, run, and quietly
 * match nothing the moment a row was flagged.
 */
public interface CharacterDeletionRepository extends Repository<CharacterAvatar, Integer> {

    /**
     * Flag everything this owner has.
     *
     * <p>Rows already held by this same saga are matched again so a retry is harmless, and
     * rows held by a different saga are left alone — releasing or deleting someone else's
     * lock is worse than failing to take it.
     */
    @Modifying
    @Query(value = """
            UPDATE character_avatar
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE owner_subject = :ownerSubject
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markByOwner(@Param("ownerSubject") String ownerSubject, @Param("sagaId") String sagaId);

    /** The character-scoped saga: one character, and only if the caller owns it. */
    @Modifying
    @Query(value = """
            UPDATE character_avatar
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE id IN (:characterIds) AND owner_subject = :ownerSubject
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markByIds(@Param("ownerSubject") String ownerSubject, @Param("characterIds") Collection<Integer> characterIds,
                  @Param("sagaId") String sagaId);

    /** The compensation. Scoped to one saga, so it can only give back what it took. */
    @Modifying
    @Query(value = """
            UPDATE character_avatar
            SET deletion_state = 'ACTIVE', deletion_saga_id = NULL
            WHERE deletion_saga_id = :sagaId
            """, nativeQuery = true)
    int unmark(@Param("sagaId") String sagaId);

    /**
     * Phase 2. Details, inventory, equipment and quests go with the character: every one
     * of those tables has an ON DELETE CASCADE foreign key to it, so this one statement
     * removes the whole sheet.
     */
    @Modifying
    @Query(value = "DELETE FROM character_avatar WHERE deletion_saga_id = :sagaId", nativeQuery = true)
    int purge(@Param("sagaId") String sagaId);

    /**
     * Which characters this saga is holding.
     *
     * <p>This is the answer the rest of the saga runs on. StoryPathManager and
     * RecapManager hold nothing keyed by owner, so these ids are the only way either of
     * them can be told what to delete.
     */
    @Query(value = "SELECT id FROM character_avatar WHERE deletion_saga_id = :sagaId ORDER BY id",
            nativeQuery = true)
    List<Integer> markedCharacterIds(@Param("sagaId") String sagaId);
}
