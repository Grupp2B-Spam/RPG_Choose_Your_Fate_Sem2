package dk.ek.gruppe2.recapmanager.integration;

import dk.ek.gruppe2.recapmanager.deletion.RecapDeletionRepository;

import dk.ek.gruppe2.recapmanager.enums.AiRequestType;
import dk.ek.gruppe2.recapmanager.model.CharacterOwnership;
import dk.ek.gruppe2.recapmanager.model.CharacterPath;
import dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository;
import dk.ek.gruppe2.recapmanager.repository.CharacterPathRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RecapManager's saga steps, and the invisibility that makes the flag mean anything.
 *
 * <p>Two things are worth proving beyond the obvious. That a recap is flagged even when
 * its character has no ownership row — the owner column is nullable and backfilled from
 * reads, so flagging by owner alone would leave recaps behind. And that a flagged row is
 * invisible to the ownership check, because that check is what every recap request passes
 * through.
 *
 * <p>Runs on H2 with the schema generated from the entities: no Docker.
 */
@DataJpaTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        // The entities declare MySQL column types verbatim, so the stand-in database has to
        // answer to MySQL as well: the default replacement datasource is plain H2 and chokes
        // on DATETIME before a single test runs.
        "spring.test.database.replace=NONE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:recap-deletion;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
class RecapDeletionIT {
    private static final String OWNER = "11111111-2222-3333-4444-555555555555";
    private static final String SOMEONE_ELSE = "99999999-8888-7777-6666-555555555555";
    private static final int OWNED = 101;
    private static final int ALSO_OWNED = 102;
    private static final int UNCLAIMED = 103;
    private static final int STRANGERS = 201;
    private static final String SAGA = UUID.randomUUID().toString();
    private static final String ANOTHER_SAGA = UUID.randomUUID().toString();

    @Autowired
    private RecapDeletionRepository deletion;

    @Autowired
    private CharacterOwnershipRepository ownership;

    @Autowired
    private CharacterPathRepository paths;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void seed() {
        entityManager.persist(new CharacterOwnership(OWNED, OWNER));
        entityManager.persist(new CharacterOwnership(ALSO_OWNED, OWNER));
        entityManager.persist(new CharacterOwnership(STRANGERS, SOMEONE_ELSE));
        persistRecap(OWNED, "Alda walked into the forest.");
        persistRecap(ALSO_OWNED, "Bram stayed on the road.");
        // A recap whose ownership row was never written: migration V5 could not turn the
        // old numeric account ids into Keycloak subjects, so rows like this exist.
        persistRecap(UNCLAIMED, "Somebody went north.");
        persistRecap(STRANGERS, "Cass crossed the river.");
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void markingByOwnerHidesTheRecapsAndTheOwnershipRows() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        entityManager.clear();

        // The ownership check every recap request goes through now says no.
        assertThat(ownership.findById(OWNED)).isEmpty();
        assertThat(ownership.findById(ALSO_OWNED)).isEmpty();

        // And the recap itself is not there to be served.
        assertThat(paths.findByCharacterIdAndRequestType(OWNED, AiRequestType.PATH_SUMMARY)).isNull();
        assertThat(paths.findAll()).extracting(CharacterPath::getCharacterId)
                .containsExactlyInAnyOrder(UNCLAIMED, STRANGERS);

        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(OWNED, ALSO_OWNED);
    }

    @Test
    void theCharacterIdsReachTheRecapsThatHaveNoOwnershipRow() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        // What CharacterManager reported. The owner key could not have found 103.
        deletion.markOwnershipByIds(List.of(OWNED, ALSO_OWNED, UNCLAIMED), SAGA);
        deletion.markPathsByIds(List.of(OWNED, ALSO_OWNED, UNCLAIMED), SAGA);
        entityManager.clear();

        assertThat(paths.findAll()).extracting(CharacterPath::getCharacterId).containsExactly(STRANGERS);
        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(OWNED, ALSO_OWNED, UNCLAIMED);
    }

    @Test
    void nobodyElsesRecapsMove() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        deletion.markPathsByIds(List.of(OWNED, ALSO_OWNED, UNCLAIMED), SAGA);
        entityManager.clear();

        assertThat(ownership.findById(STRANGERS)).isPresent();
        assertThat(paths.findByCharacterIdAndRequestType(STRANGERS, AiRequestType.PATH_SUMMARY)).isNotNull();
    }

    @Test
    void unmarkingRestoresEverythingTheSagaTook() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        deletion.markPathsByIds(List.of(UNCLAIMED), SAGA);
        deletion.markOwnershipByIds(List.of(UNCLAIMED), SAGA);
        entityManager.clear();

        deletion.unmarkPaths(SAGA);
        deletion.unmarkOwnership(SAGA);
        entityManager.clear();

        assertThat(ownership.findById(OWNED)).isPresent();
        assertThat(paths.findAll()).extracting(CharacterPath::getCharacterId)
                .containsExactlyInAnyOrder(OWNED, ALSO_OWNED, UNCLAIMED, STRANGERS);
        assertThat(deletion.markedCharacterIds(SAGA)).isEmpty();
    }

    @Test
    void purgingRemovesTheRecapsAndThenTheOwnershipRows() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        entityManager.clear();

        int removed = deletion.purgePaths(SAGA) + deletion.purgeOwnership(SAGA);
        entityManager.clear();

        assertThat(removed).isEqualTo(4);
        assertThat(paths.findAll()).extracting(CharacterPath::getCharacterId)
                .containsExactlyInAnyOrder(UNCLAIMED, STRANGERS);
        assertThat(ownership.findById(STRANGERS)).isPresent();
        assertThat(deletion.markedCharacterIds(SAGA)).isEmpty();
    }

    @Test
    void oneSagaCannotTakeOrReleaseAnothersRows() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        entityManager.clear();

        assertThat(deletion.markOwnershipBySubject(OWNER, ANOTHER_SAGA)).isZero();
        assertThat(deletion.unmarkPaths(ANOTHER_SAGA)).isZero();
        assertThat(deletion.purgeOwnership(ANOTHER_SAGA)).isZero();
        entityManager.clear();

        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(OWNED, ALSO_OWNED);
    }

    @Test
    void markingTwiceForTheSameSagaIsHarmless() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        entityManager.clear();

        deletion.markOwnershipBySubject(OWNER, SAGA);
        deletion.markPathsBySubject(OWNER, SAGA);
        entityManager.clear();

        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(OWNED, ALSO_OWNED);
    }

    @Test
    void aFlaggedOwnershipRowIsVisibleToTheSagaEvenThoughReadsCannotSeeIt() {
        deletion.markOwnershipBySubject(OWNER, SAGA);
        entityManager.clear();

        assertThat(ownership.findById(OWNED)).isEmpty();
        assertThat(deletion.pendingOwnershipRows(OWNED)).isOne();
        assertThat(deletion.pendingOwnershipRows(STRANGERS)).isZero();
    }

    private void persistRecap(int characterId, String summary) {
        var path = new CharacterPath();
        path.setCharacterId(characterId);
        path.setRequestType(AiRequestType.PATH_SUMMARY);
        path.setSummary(summary);
        path.setLastProcessedSequence(3);
        entityManager.persist(path);
    }
}
