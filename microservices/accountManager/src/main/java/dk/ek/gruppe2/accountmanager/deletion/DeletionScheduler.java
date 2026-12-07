package dk.ek.gruppe2.accountmanager.deletion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The two things nobody is around to do.
 *
 * <p>Phase 2 is one of them: the grace period runs for days, so the second half of the
 * saga has no request to run inside. The other is less obvious and matters more — a saga
 * abandoned halfway through phase 1 has participants marked and no orchestrator left to
 * unmark them, and nothing about that state draws attention to itself.
 *
 * <p>Switchable off so a second instance does not run the same sweeps. One scheduler is
 * enough, and two would race each other through the same rows.
 */
@Component
@ConditionalOnProperty(name = "app.deletion.scheduler.enabled", havingValue = "true", matchIfMissing = true)
class DeletionScheduler {
    private static final Logger log = LoggerFactory.getLogger(DeletionScheduler.class);

    private final DeletionOrchestrator orchestrator;

    DeletionScheduler(DeletionOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${app.deletion.sweep-interval:PT30S}",
            initialDelayString = "${app.deletion.sweep-interval:PT30S}")
    void sweep() {
        try {
            orchestrator.recoverStalled();
        } catch (RuntimeException failure) {
            // A sweep that throws stops rescheduling itself, which is the one way this
            // safety net can disappear quietly.
            log.error("Recovery sweep failed", failure);
        }
        try {
            orchestrator.purgeDue();
        } catch (RuntimeException failure) {
            log.error("Purge sweep failed", failure);
        }
    }
}
