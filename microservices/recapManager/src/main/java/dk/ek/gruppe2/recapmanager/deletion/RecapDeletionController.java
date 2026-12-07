package dk.ek.gruppe2.recapmanager.deletion;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * RecapManager's part in the account deletion saga.
 *
 * <p>Three synchronous, idempotent calls. The response is the confirmation; there is no
 * second message back and nothing for the orchestrator to correlate.
 *
 * <p>Recaps were considered for the exemption TextToSpeechManager has — the argument being
 * that a recap derived from a sequence of choices could be reused by another player who
 * made the same ones. It does not hold. A recap covers a whole playthrough, and two
 * players making the same choices in the same order far enough in essentially never
 * happens, so a content hash that exactly one player ever produces is a fingerprint of
 * that player's session under a different column name.
 */
@RestController
@RequestMapping("/internal/deletion")
public class RecapDeletionController {
    private final RecapDeletionRepository recaps;

    public RecapDeletionController(RecapDeletionRepository recaps) {
        this.recaps = recaps;
    }

    @PostMapping("/mark")
    @Transactional
    @Operation(summary = "Flag an owner's recaps and ownership rows as pending deletion")
    public DeletionResult mark(@Valid @RequestBody DeletionCommand command) {
        int affected = recaps.markOwnershipBySubject(command.ownerSubject(), command.sagaId())
                + recaps.markPathsBySubject(command.ownerSubject(), command.sagaId());
        if (command.characterIds() != null && !command.characterIds().isEmpty()) {
            affected += recaps.markOwnershipByIds(command.characterIds(), command.sagaId())
                    + recaps.markPathsByIds(command.characterIds(), command.sagaId());
        }
        return new DeletionResult(command.sagaId(), recaps.markedCharacterIds(command.sagaId()), affected);
    }

    @PostMapping("/unmark")
    @Transactional
    @Operation(summary = "Release the rows one saga flagged")
    public DeletionResult unmark(@Valid @RequestBody DeletionCommand command) {
        int affected = recaps.unmarkPaths(command.sagaId()) + recaps.unmarkOwnership(command.sagaId());
        return new DeletionResult(command.sagaId(), List.of(), affected);
    }

    /** Recaps first, then the ownership rows that point at them. */
    @PostMapping("/purge")
    @Transactional
    @Operation(summary = "Hard-delete the recaps and ownership rows one saga flagged")
    public DeletionResult purge(@Valid @RequestBody DeletionCommand command) {
        int affected = recaps.purgePaths(command.sagaId()) + recaps.purgeOwnership(command.sagaId());
        return new DeletionResult(command.sagaId(), List.of(), affected);
    }

    public record DeletionCommand(@NotBlank String sagaId, @NotBlank String ownerSubject,
                                  Integer legacyAccountId, List<Integer> characterIds) {
        public DeletionCommand {
            // The saga id becomes a lock value; an arbitrary string would let a caller
            // invent a lock nothing else knows how to clear.
            UUID.fromString(sagaId);
        }
    }

    public record DeletionResult(String sagaId, List<Integer> characterIds, int affectedRows) {}
}
