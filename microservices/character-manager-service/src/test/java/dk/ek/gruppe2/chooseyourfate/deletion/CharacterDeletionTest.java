package dk.ek.gruppe2.chooseyourfate.deletion;

import dk.ek.gruppe2.chooseyourfate.model.CharacterAvatar;
import dk.ek.gruppe2.chooseyourfate.model.Inventory;
import dk.ek.gruppe2.chooseyourfate.model.RaceDetails;
import dk.ek.gruppe2.chooseyourfate.repository.CharacterAvatarRepository;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryRepository;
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
 * What CharacterManager contributes to the saga, and what it has to hide while it does.
 *
 * <p>The flag is only worth anything if a flagged character really is invisible. That is
 * not one check: a character is reachable by listing, by id, and through the joins that
 * the inventory and equipment lookups make on their way to an ownership check, and all
 * three have to go dark together.
 *
 * <p>Runs on H2 with the schema generated from the entities, so it needs no Docker. The
 * MySQL-specific migration is exercised by the Testcontainers tests instead.
 */
@DataJpaTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:character-deletion;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
class CharacterDeletionTest {
    private static final String OWNER = "11111111-2222-3333-4444-555555555555";
    private static final String SOMEONE_ELSE = "99999999-8888-7777-6666-555555555555";
    private static final String SAGA = UUID.randomUUID().toString();
    private static final String ANOTHER_SAGA = UUID.randomUUID().toString();

    @Autowired
    private CharacterDeletionRepository deletion;

    @Autowired
    private CharacterAvatarRepository characters;

    @Autowired
    private InventoryRepository inventories;

    @Autowired
    private EntityManager entityManager;

    private Integer first;
    private Integer second;
    private Integer somebodyElses;
    private Integer firstInventory;

    @BeforeEach
    void seed() {
        var race = new RaceDetails();
        race.setId(1);
        race.setName("Elf");
        race.setStartingChapter(1);
        race.setStartingScene(1);
        entityManager.persist(race);

        first = persistCharacter(race, OWNER, "Alda").getId();
        second = persistCharacter(race, OWNER, "Bram").getId();
        somebodyElses = persistCharacter(race, SOMEONE_ELSE, "Cass").getId();

        var inventory = new Inventory();
        inventory.setCharacter(entityManager.find(CharacterAvatar.class, first));
        entityManager.persist(inventory);
        firstInventory = inventory.getId();

        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void markingHidesTheOwnersCharactersFromEveryReadPath() {
        int affected = deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        assertThat(affected).isEqualTo(2);

        // Listing.
        assertThat(characters.findByOwnerSubject(OWNER)).isEmpty();
        assertThat(characters.countByOwnerSubject(OWNER)).isZero();

        // Loading one by id, which is how every character-scoped request starts.
        assertThat(characters.findByIdAndOwnerSubject(first, OWNER)).isEmpty();

        // And through the join: the inventory lookup reaches the character to check who
        // owns it, so a pending character takes its inventory out of reach with it.
        assertThat(inventories.findByCharacter_IdAndCharacter_OwnerSubject(first, OWNER)).isEmpty();
        assertThat(inventories.findByIdAndCharacter_OwnerSubject(firstInventory, OWNER)).isEmpty();

        // Nothing is deleted, and the saga can still see what it holds.
        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(first, second);
    }

    @Test
    void anotherPlayersCharactersAreUntouched() {
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        assertThat(characters.findByOwnerSubject(SOMEONE_ELSE))
                .extracting(CharacterAvatar::getId)
                .containsExactly(somebodyElses);
    }

    @Test
    void unmarkingBringsThemBackExactlyAsTheyWere() {
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        int released = deletion.unmark(SAGA);
        entityManager.clear();

        assertThat(released).isEqualTo(2);
        assertThat(characters.findByOwnerSubject(OWNER))
                .extracting(CharacterAvatar::getId)
                .containsExactly(first, second);
        assertThat(inventories.findByCharacter_IdAndCharacter_OwnerSubject(first, OWNER)).isPresent();
        assertThat(deletion.markedCharacterIds(SAGA)).isEmpty();
    }

    @Test
    void markingTwiceForTheSameSagaChangesNothing() {
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        // Phase 1 can be retried, so the second call has to be as harmless as the first.
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(first, second);
    }

    @Test
    void oneSagaCannotTakeOrReleaseAnothersRows() {
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        assertThat(deletion.markByOwner(OWNER, ANOTHER_SAGA))
                .as("the rows are already locked by a different saga")
                .isZero();
        assertThat(deletion.unmark(ANOTHER_SAGA)).isZero();
        assertThat(deletion.purge(ANOTHER_SAGA)).isZero();
        entityManager.clear();

        // The first saga still holds them, and they are still there to be released.
        assertThat(deletion.markedCharacterIds(SAGA)).containsExactly(first, second);
    }

    @Test
    void purgingRemovesTheCharacterAndEverythingHangingOffIt() {
        deletion.markByOwner(OWNER, SAGA);
        entityManager.clear();

        int removed = deletion.purge(SAGA);
        entityManager.clear();

        assertThat(removed).isEqualTo(2);
        assertThat(deletion.markedCharacterIds(SAGA)).isEmpty();
        assertThat(characters.findByOwnerSubject(OWNER)).isEmpty();
        // The inventory row went with its character through the cascading foreign key.
        assertThat(inventories.findById(firstInventory)).isEmpty();
        // And nobody else's data moved.
        assertThat(characters.findByOwnerSubject(SOMEONE_ELSE)).hasSize(1);
    }

    @Test
    void aCharacterScopedSagaTakesOnlyTheCharacterItNames() {
        int affected = deletion.markByIds(OWNER, List.of(first), SAGA);
        entityManager.clear();

        assertThat(affected).isOne();
        assertThat(characters.findByOwnerSubject(OWNER))
                .extracting(CharacterAvatar::getId)
                .containsExactly(second);
    }

    @Test
    void aCharacterScopedSagaCannotNameSomebodyElsesCharacter() {
        // The owner is checked here as well as in the orchestrator: the saga id arrives
        // over the wire, and a participant that trusts it has no ownership rule at all.
        assertThat(deletion.markByIds(OWNER, List.of(somebodyElses), SAGA)).isZero();
        entityManager.clear();

        assertThat(characters.findByOwnerSubject(SOMEONE_ELSE)).hasSize(1);
    }

    private CharacterAvatar persistCharacter(RaceDetails race, String owner, String name) {
        var character = new CharacterAvatar();
        character.setOwnerSubject(owner);
        character.setRaceDetails(race);
        character.setName(name);
        character.setFlag("{}");
        character.setChapter(1);
        character.setScene(1);
        entityManager.persist(character);
        return character;
    }
}
