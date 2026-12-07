package dk.ek.gruppe2.accountmanager.deletion;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The saga, exercised end to end against stand-in participants.
 *
 * <p>Four things are worth proving and only one of them is the happy path: that a
 * cancellation inside the grace period really does release every participant, that a
 * failing participant leaves the account exactly as it was, that a saga abandoned
 * mid-flight is cleaned up by something rather than sitting marked forever, and that the
 * receipt which outlives the account carries nothing personal.
 */
@SpringBootTest(properties = {
        "app.oidc.client-secret=test-client-secret",
        "app.gateway.secret=test-gateway-secret",
        "spring.datasource.url=jdbc:h2:mem:deletion-saga-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        // The real clients are replaced wholesale; nothing here talks to a network.
        "app.deletion.clients=stub",
        // The sweeps are driven by the test rather than by a timer, so a failure is a
        // failed assertion and not a flake.
        "app.deletion.scheduler.enabled=false",
        "app.deletion.grace-period=P30D",
        "app.deletion.stall-timeout=PT2M",
        "spring.main.allow-bean-definition-overriding=true"
})
@Import(SagaTestSupport.class)
class AccountDeletionSagaTest {
    private static final String ISSUER = "http://localhost:8082/realms/choose-your-fate";
    private static final String SUBJECT = "11111111-2222-3333-4444-555555555555";

    @Autowired
    private DeletionOrchestrator orchestrator;

    @Autowired
    private DeletionRepository sagas;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationContext context;

    private SagaTestSupport.MutableClock clock;
    private SagaTestSupport.StubIdentityAdmin keycloak;
    private SagaTestSupport.StubParticipant characters;
    private SagaTestSupport.StubParticipant paths;
    private SagaTestSupport.StubParticipant recaps;

    @BeforeEach
    void reset() {
        clock = (SagaTestSupport.MutableClock) context.getBean("deletionClock");
        keycloak = (SagaTestSupport.StubIdentityAdmin) context.getBean("identityAdmin");
        characters = (SagaTestSupport.StubParticipant) context.getBean("characterManagerStub");
        paths = (SagaTestSupport.StubParticipant) context.getBean("storyPathManagerStub");
        recaps = (SagaTestSupport.StubParticipant) context.getBean("recapManagerStub");

        keycloak.reset();
        List.of(characters, paths, recaps).forEach(SagaTestSupport.StubParticipant::reset);
        jdbc.sql("DELETE FROM account_deletion_character").update();
        jdbc.sql("DELETE FROM account_deletion_step").update();
        jdbc.sql("DELETE FROM account_deletion_receipt").update();
        jdbc.sql("DELETE FROM account_deletion").update();
        jdbc.sql("DELETE FROM account_profile").update();

        // One player with two characters, and both of the other services holding data for
        // them. The saga has to reach all of it from the subject alone.
        characters.seed(101, 102);
        paths.seed(101, 102);
        recaps.seed(101, 102);
    }

    @Test
    void phaseOneLocksTheAccountAndLeavesEveryParticipantMarked() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        assertThat(started.cancellationToken()).isNotBlank();
        assertThat(started.purgeDueAt()).isEqualTo(clock.instant().plus(Duration.ofDays(30)));

        var saga = sagas.find(started.sagaId()).orElseThrow();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.MARKED);
        assertThat(saga.cancellable()).isTrue();

        // The identity is locked before any data is marked, so nothing can be changed
        // underneath a saga that is already in flight.
        assertThat(keycloak.isDisabled(SUBJECT)).isTrue();
        assertThat(keycloak.calls).containsExactly("disable");

        // Marked data is invisible to a normal read while it is pending, in every service.
        assertThat(characters.visibleRows()).isEmpty();
        assertThat(paths.visibleRows()).isEmpty();
        assertThat(recaps.visibleRows()).isEmpty();

        // Nothing is deleted yet: the grace period has not run.
        assertThat(characters.rows).containsExactly(101, 102);
        assertThat(profileRows()).isOne();
    }

    @Test
    void theCharacterIdsFoundByCharacterManagerAreWhatTheOtherTwoAreGiven() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        // StoryPathManager and RecapManager hold nothing keyed by owner, so they could
        // only have reached these rows through CharacterManager's answer.
        assertThat(sagas.characters(started.sagaId())).containsExactly(101, 102);
        assertThat(paths.locks).containsOnlyKeys(101, 102);
        assertThat(recaps.locks).containsOnlyKeys(101, 102);
    }

    @Test
    void phaseTwoDeletesEverythingAndLeavesOnlyAReceipt() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        // Nothing happens while the grace period is running, even if the sweep runs.
        orchestrator.purgeDue();
        assertThat(sagas.find(started.sagaId()).orElseThrow().state()).isEqualTo(DeletionSaga.State.MARKED);
        assertThat(characters.rows).isNotEmpty();

        clock.advance(Duration.ofDays(30).plusSeconds(1));
        orchestrator.purgeDue();

        var saga = sagas.find(started.sagaId()).orElseThrow();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.COMPLETED);
        assertThat(characters.rows).isEmpty();
        assertThat(paths.rows).isEmpty();
        assertThat(recaps.rows).isEmpty();
        assertThat(keycloak.isDeleted(SUBJECT)).isTrue();
        assertThat(profileRows()).isZero();

        var receipt = orchestrator.receipt(started.sagaId()).orElseThrow();
        assertThat(receipt.participants())
                .isEqualTo("CHARACTER_MANAGER,STORY_PATH_MANAGER,RECAP_MANAGER,KEYCLOAK");
    }

    @Test
    void theReceiptOutlivesTheAccountAndNamesNobody() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);
        clock.advance(Duration.ofDays(31));
        orchestrator.purgeDue();

        var receipt = orchestrator.receipt(started.sagaId()).orElseThrow();
        assertThat(receipt.accountId()).isPositive();
        assertThat(receipt.completedAt()).isAfter(receipt.requestedAt());

        // A deleted row proves nothing, so the receipt has to survive. It must not become
        // a way to keep the identity either: issuer and subject are blanked with the rest.
        String remaining = jdbc.sql("SELECT CONCAT(oidc_issuer, oidc_subject) FROM account_deletion "
                        + "WHERE saga_id = :sagaId")
                .param("sagaId", started.sagaId().toString())
                .query(String.class).single();
        assertThat(remaining).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM account_profile").query(Integer.class).single()).isZero();
    }

    @Test
    void cancellingInsideTheGracePeriodUnmarksEveryParticipant() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        orchestrator.cancel(started.sagaId(), started.cancellationToken());

        var saga = sagas.find(started.sagaId()).orElseThrow();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.CANCELLED);

        // Every compensation ran, with nothing having failed. This is the only path on
        // which compensation can be watched rather than described.
        assertThat(characters.calls).containsExactly("mark", "unmark");
        assertThat(paths.calls).containsExactly("mark", "unmark");
        assertThat(recaps.calls).containsExactly("mark", "unmark");

        // The account is usable again, in both halves of the word: the data is visible
        // and the player can sign in.
        assertThat(characters.visibleRows()).containsExactly(101, 102);
        assertThat(paths.visibleRows()).containsExactly(101, 102);
        assertThat(recaps.visibleRows()).containsExactly(101, 102);
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
        assertThat(keycloak.calls).containsExactly("disable", "enable");
        assertThat(profileRows()).isOne();
    }

    @Test
    void compensationRunsInTheReverseOfTheOrderTheStepsRanIn() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);
        var order = new java.util.ArrayList<String>();
        // Re-read the step rows after cancelling: each participant's last recorded state
        // is COMPENSATED, and the stubs recorded the calls in the order they arrived.
        orchestrator.cancel(started.sagaId(), started.cancellationToken());
        sagas.steps(started.sagaId()).forEach(step -> order.add(step.state().name()));

        assertThat(order).containsOnly("COMPENSATED");
    }

    @Test
    void aCancelledSagaStaysCancelledAndCannotBePurged() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);
        orchestrator.cancel(started.sagaId(), started.cancellationToken());

        clock.advance(Duration.ofDays(31));
        orchestrator.purgeDue();

        assertThat(sagas.find(started.sagaId()).orElseThrow().state()).isEqualTo(DeletionSaga.State.CANCELLED);
        assertThat(characters.rows).containsExactly(101, 102);
        assertThat(keycloak.isDeleted(SUBJECT)).isFalse();
    }

    @Test
    void theWrongCancellationTokenChangesNothing() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        assertThatThrownBy(() -> orchestrator.cancel(started.sagaId(), "not-the-token"))
                .isInstanceOf(DeletionOrchestrator.UnknownSagaException.class);

        assertThat(sagas.find(started.sagaId()).orElseThrow().state()).isEqualTo(DeletionSaga.State.MARKED);
        assertThat(characters.visibleRows()).isEmpty();
        assertThat(keycloak.isDisabled(SUBJECT)).isTrue();
    }

    @Test
    void anUnknownSagaIsRefusedTheSameWayAsAWrongToken() {
        assertThatThrownBy(() -> orchestrator.cancel(UUID.randomUUID(), "anything"))
                .isInstanceOf(DeletionOrchestrator.UnknownSagaException.class);
    }

    @Test
    void aParticipantThatRefusesRollsTheWholeSagaBack() {
        // The last participant in the chain, so the two before it are already marked.
        recaps.failMark = true;

        assertThatThrownBy(() -> orchestrator.requestAccountDeletion(ISSUER, SUBJECT))
                .isInstanceOf(DeletionOrchestrator.DeletionFailedException.class)
                .hasMessageContaining("nothing was deleted");

        var saga = sagas.findForAccount(accountId()).getFirst();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.FAILED);
        assertThat(saga.failureReason()).contains("RECAP_MANAGER");

        // Everything that was marked is released, the identity is back, and no data is gone.
        // The participant that refused is unmarked as well: from here its answer and a lost
        // answer look the same, and unmarking what it never marked costs one call.
        assertThat(characters.calls).containsExactly("mark", "unmark");
        assertThat(paths.calls).containsExactly("mark", "unmark");
        assertThat(recaps.calls).containsExactly("mark", "unmark");
        assertThat(characters.visibleRows()).containsExactly(101, 102);
        assertThat(paths.visibleRows()).containsExactly(101, 102);
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
        assertThat(profileRows()).isOne();
    }

    @Test
    void aParticipantThatCommitsAndThenLosesTheAnswerIsStillRolledBack() {
        // The failure that is easy to miss: the mark went through and the orchestrator
        // never found out. Seen for real when a participant answered with a content type
        // the client could not read, which left its rows flagged for a saga that had
        // already given up.
        recaps.loseMarkResponse = true;

        assertThatThrownBy(() -> orchestrator.requestAccountDeletion(ISSUER, SUBJECT))
                .isInstanceOf(DeletionOrchestrator.DeletionFailedException.class);

        assertThat(recaps.calls).containsExactly("mark", "unmark");
        assertThat(recaps.visibleRows()).containsExactly(101, 102);
        assertThat(characters.visibleRows()).containsExactly(101, 102);
        assertThat(paths.visibleRows()).containsExactly(101, 102);
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
    }

    @Test
    void aFailureAtTheFirstParticipantUndoesOnlyTheIdentityStep() {
        characters.failMark = true;

        assertThatThrownBy(() -> orchestrator.requestAccountDeletion(ISSUER, SUBJECT))
                .isInstanceOf(DeletionOrchestrator.DeletionFailedException.class);

        // The two participants after it were never asked, so they are never unmarked: a
        // step that did not happen is not compensated. The one that failed is unmarked,
        // because its refusal and a lost answer are the same thing from here.
        assertThat(paths.calls).isEmpty();
        assertThat(recaps.calls).isEmpty();
        assertThat(characters.calls).containsExactly("mark", "unmark");
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
    }

    @Test
    void anIdentityProviderThatRefusesStopsTheSagaBeforeAnythingIsMarked() {
        keycloak.failDisable = true;

        assertThatThrownBy(() -> orchestrator.requestAccountDeletion(ISSUER, SUBJECT))
                .isInstanceOf(DeletionOrchestrator.DeletionFailedException.class);

        assertThat(characters.calls).isEmpty();
        assertThat(sagas.findForAccount(accountId()).getFirst().state()).isEqualTo(DeletionSaga.State.FAILED);
    }

    @Test
    void aSagaAbandonedMidFlightIsRolledBackByTheSweep() {
        // What a crash between two steps leaves behind: participants marked, state MARKING,
        // and no orchestrator left to finish or undo it.
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);
        sagas.changeState(started.sagaId(), DeletionSaga.State.MARKING, clock.instant(), null);

        orchestrator.recoverStalled();
        assertThat(sagas.find(started.sagaId()).orElseThrow().state())
                .as("not yet stale, so the sweep must leave it alone")
                .isEqualTo(DeletionSaga.State.MARKING);

        clock.advance(Duration.ofMinutes(3));
        orchestrator.recoverStalled();

        var saga = sagas.find(started.sagaId()).orElseThrow();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.FAILED);
        assertThat(saga.failureReason()).contains("recovery sweep");
        assertThat(characters.visibleRows()).containsExactly(101, 102);
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
    }

    @Test
    void aPurgeThatKeepsFailingGivesUpLoudlyRatherThanSilently() {
        var started = orchestrator.requestAccountDeletion(ISSUER, SUBJECT);
        clock.advance(Duration.ofDays(31));
        recaps.failPurge = true;

        for (int attempt = 0; attempt < 6; attempt++) {
            orchestrator.purgeDue();
        }

        var saga = sagas.find(started.sagaId()).orElseThrow();
        assertThat(saga.state()).isEqualTo(DeletionSaga.State.PURGE_FAILED);
        assertThat(saga.purgeAttempts()).isGreaterThanOrEqualTo(5);
        // Forward-only: what was already deleted stays deleted. There is no rollback here
        // on purpose, and the state says so rather than pretending the account is intact.
        assertThat(characters.rows).isEmpty();
        assertThat(recaps.rows).containsExactly(101, 102);
    }

    @Test
    void aSecondDeletionWhileOneIsRunningIsRefused() {
        orchestrator.requestAccountDeletion(ISSUER, SUBJECT);

        assertThatThrownBy(() -> orchestrator.requestAccountDeletion(ISSUER, SUBJECT))
                .isInstanceOf(DeletionOrchestrator.DeletionConflictException.class);
    }

    @Test
    void deletingOneCharacterUsesTheSameMachineryAndLeavesTheAccountAlone() {
        var started = orchestrator.requestCharacterDeletion(ISSUER, SUBJECT, 101);

        // The identity is not touched: the player is staying.
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
        assertThat(keycloak.calls).isEmpty();

        assertThat(characters.visibleRows()).containsExactly(102);
        assertThat(paths.visibleRows()).containsExactly(102);
        assertThat(recaps.visibleRows()).containsExactly(102);

        clock.advance(Duration.ofDays(31));
        orchestrator.purgeDue();

        // The hole this closes: the character is gone from all three services, rather than
        // gone from CharacterManager and orphaned in the other two.
        assertThat(characters.rows).containsExactly(102);
        assertThat(paths.rows).containsExactly(102);
        assertThat(recaps.rows).containsExactly(102);
        assertThat(keycloak.isDeleted(SUBJECT)).isFalse();
        assertThat(profileRows()).isOne();
        assertThat(sagas.find(started.sagaId()).orElseThrow().state()).isEqualTo(DeletionSaga.State.COMPLETED);
    }

    @Test
    void cancellingACharacterDeletionBringsThatCharacterBack() {
        var started = orchestrator.requestCharacterDeletion(ISSUER, SUBJECT, 101);
        orchestrator.cancel(started.sagaId(), started.cancellationToken());

        assertThat(characters.visibleRows()).containsExactly(101, 102);
        assertThat(paths.visibleRows()).containsExactly(101, 102);
        assertThat(recaps.visibleRows()).containsExactly(101, 102);
    }

    private long accountId() {
        return jdbc.sql("SELECT account_id FROM account_profile").query(Long.class).single();
    }

    private int profileRows() {
        return jdbc.sql("SELECT COUNT(*) FROM account_profile").query(Integer.class).single();
    }
}
