package dk.ek.gruppe2.chooseyourfate.deletion;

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
 * CharacterManager's part in the account deletion saga.
 *
 * <p>Three calls, all synchronous and all idempotent. There is no confirmation message
 * back to the orchestrator because there does not need to be one: the response is the
 * confirmation, and a step that did not answer did not happen.
 *
 * <p>Service-to-service only. The caller is AccountManager's service account, which holds
 * the ACCOUNT_DELETION role; no player can reach these, and no player token
 * carries that role.
 */
@RestController
@RequestMapping("/internal/deletion")
public class CharacterDeletionController {
    private final CharacterDeletionRepository characters;

    public CharacterDeletionController(CharacterDeletionRepository characters) {
        this.characters = characters;
    }

    /**
     * Flag this owner's characters and report which ones.
     *
     * <p>The ids in the answer are what StoryPathManager and RecapManager are given,
     * because neither of them can find a player's rows on its own.
     */
    @PostMapping("/mark")
    @Transactional
    @Operation(summary = "Flag an owner's characters as pending deletion for one saga")
    public DeletionResult mark(@Valid @RequestBody DeletionCommand command) {
        int affected = command.characterIds() == null || command.characterIds().isEmpty()
                ? characters.markByOwner(command.ownerSubject(), command.sagaId())
                : characters.markByIds(command.ownerSubject(), command.characterIds(), command.sagaId());
        return new DeletionResult(command.sagaId(), characters.markedCharacterIds(command.sagaId()), affected);
    }

    /** Release the flag. The compensating action for {@link #mark}. */
    @PostMapping("/unmark")
    @Transactional
    @Operation(summary = "Release the characters one saga flagged")
    public DeletionResult unmark(@Valid @RequestBody DeletionCommand command) {
        return new DeletionResult(command.sagaId(), List.of(), characters.unmark(command.sagaId()));
    }

    /** Phase 2: delete for good. Nothing undoes this, and nothing is meant to. */
    @PostMapping("/purge")
    @Transactional
    @Operation(summary = "Hard-delete the characters one saga flagged")
    public DeletionResult purge(@Valid @RequestBody DeletionCommand command) {
        return new DeletionResult(command.sagaId(), List.of(), characters.purge(command.sagaId()));
    }

    /**
     * @param legacyAccountId carried for the participants that are still keyed by the
     *                        pre-Keycloak numeric id. CharacterManager is not one of them
     *                        and ignores it; the contract is the same for all three so the
     *                        orchestrator has one command to send.
     */
    public record DeletionCommand(@NotBlank String sagaId, @NotBlank String ownerSubject,
                                  Integer legacyAccountId, List<Integer> characterIds) {
        public DeletionCommand {
            // A saga id that is not a UUID would still be a usable lock value, and that is
            // the problem: it would let a caller invent a lock nothing else can clear.
            UUID.fromString(sagaId);
        }
    }

    public record DeletionResult(String sagaId, List<Integer> characterIds, int affectedRows) {}
}
