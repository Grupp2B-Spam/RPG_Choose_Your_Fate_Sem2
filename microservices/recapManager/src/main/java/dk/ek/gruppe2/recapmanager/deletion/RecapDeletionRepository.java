package dk.ek.gruppe2.recapmanager.deletion;

import dk.ek.gruppe2.recapmanager.model.CharacterOwnership;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * RecapManager's three saga steps, in native SQL.
 *
 * <p>Native because both entities carry a restriction that hides flagged rows from JPQL.
 * A deletion step written in JPQL would compile, run, and quietly stop matching the moment
 * it had flagged something — which is exactly when it needs to keep working.
 *
 * <p>Both keys are used, and that is deliberate rather than defensive. {@code
 * character_ownership.owner_subject} is nullable and backfilled opportunistically from
 * authorised reads, so some rows have an owner and some do not; the character ids come
 * from CharacterManager and cover the rest. Neither key alone is trustworthy, and taking
 * the union is cheaper than deciding which one to believe.
 */
public interface RecapDeletionRepository extends Repository<CharacterOwnership, Integer> {

    @Modifying
    @Query(value = """
            UPDATE character_ownership
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE owner_subject = :ownerSubject
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markOwnershipBySubject(@Param("ownerSubject") String ownerSubject, @Param("sagaId") String sagaId);

    @Modifying
    @Query(value = """
            UPDATE character_ownership
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE character_id IN (:characterIds)
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markOwnershipByIds(@Param("characterIds") Collection<Integer> characterIds, @Param("sagaId") String sagaId);

    /** The recaps of characters this owner is known to have. */
    @Modifying
    @Query(value = """
            UPDATE character_path
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE character_id IN (SELECT character_id FROM character_ownership WHERE owner_subject = :ownerSubject)
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markPathsBySubject(@Param("ownerSubject") String ownerSubject, @Param("sagaId") String sagaId);

    /**
     * The recaps of the characters the saga names.
     *
     * <p>This is the half that does the work in practice: a recap can exist for a
     * character that has no ownership row at all, and flagging only by owner would leave
     * it behind — a recap covers a whole playthrough and is personal data however it is
     * keyed.
     */
    @Modifying
    @Query(value = """
            UPDATE character_path
            SET deletion_state = 'PENDING_DELETION', deletion_saga_id = :sagaId
            WHERE character_id IN (:characterIds)
              AND (deletion_saga_id IS NULL OR deletion_saga_id = :sagaId)
            """, nativeQuery = true)
    int markPathsByIds(@Param("characterIds") Collection<Integer> characterIds, @Param("sagaId") String sagaId);

    @Modifying
    @Query(value = """
            UPDATE character_ownership SET deletion_state = 'ACTIVE', deletion_saga_id = NULL
            WHERE deletion_saga_id = :sagaId
            """, nativeQuery = true)
    int unmarkOwnership(@Param("sagaId") String sagaId);

    @Modifying
    @Query(value = """
            UPDATE character_path SET deletion_state = 'ACTIVE', deletion_saga_id = NULL
            WHERE deletion_saga_id = :sagaId
            """, nativeQuery = true)
    int unmarkPaths(@Param("sagaId") String sagaId);

    @Modifying
    @Query(value = "DELETE FROM character_path WHERE deletion_saga_id = :sagaId", nativeQuery = true)
    int purgePaths(@Param("sagaId") String sagaId);

    @Modifying
    @Query(value = "DELETE FROM character_ownership WHERE deletion_saga_id = :sagaId", nativeQuery = true)
    int purgeOwnership(@Param("sagaId") String sagaId);

    @Query(value = """
            SELECT character_id FROM character_ownership WHERE deletion_saga_id = :sagaId
            UNION
            SELECT character_id FROM character_path WHERE deletion_saga_id = :sagaId
            ORDER BY 1
            """, nativeQuery = true)
    List<Integer> markedCharacterIds(@Param("sagaId") String sagaId);

    /** True while this character belongs to a deletion that has not finished. */
    @Query(value = """
            SELECT COUNT(*) FROM character_ownership
            WHERE character_id = :characterId AND deletion_state = 'PENDING_DELETION'
            """, nativeQuery = true)
    int pendingOwnershipRows(@Param("characterId") Integer characterId);
}
