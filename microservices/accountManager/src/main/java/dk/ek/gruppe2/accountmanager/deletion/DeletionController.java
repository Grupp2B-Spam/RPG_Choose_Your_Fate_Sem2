package dk.ek.gruppe2.accountmanager.deletion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping("/api/accounts")
class DeletionController {
    private final DeletionOrchestrator orchestrator;
    private final byte[] gatewaySecret;

    DeletionController(DeletionOrchestrator orchestrator,
                       @Value("${app.gateway.secret}") String gatewaySecret) {
        this.orchestrator = orchestrator;
        this.gatewaySecret = gatewaySecret.getBytes(UTF_8);
    }

    /**
     * Ask for the account to be deleted.
     *
     * <p>Phase 1 runs inside this request, so the answer is the outcome: either every
     * participant agreed and the grace period has started, or nothing was marked and the
     * account is exactly as it was. Doing it in the background would mean answering 202 to
     * a request whose failure the user would never hear about.
     *
     * <p>The cancellation token comes back once and is never retrievable again. It is the
     * only way back: phase 1 disables the Keycloak user, so the person entitled to cancel
     * cannot sign in to do it.
     */
    @PostMapping("/me/deletion")
    ResponseEntity<Started> requestDeletion(@AuthenticationPrincipal OidcUser user) {
        var identity = identity(user);
        var started = orchestrator.requestAccountDeletion(identity.issuer(), identity.subject());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new Started(started.sagaId(), started.purgeDueAt(), started.cancellationToken()));
    }

    /** The same saga at character granularity. The identity is untouched. */
    @PostMapping("/me/characters/{characterId}/deletion")
    ResponseEntity<Started> requestCharacterDeletion(@AuthenticationPrincipal OidcUser user,
                                                     @PathVariable int characterId) {
        if (characterId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a positive character id");
        }
        var identity = identity(user);
        var started = orchestrator.requestCharacterDeletion(identity.issuer(), identity.subject(), characterId);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new Started(started.sagaId(), started.purgeDueAt(), started.cancellationToken()));
    }

    /** Only reachable while the user still has a session, which is before phase 1 runs. */
    @GetMapping("/me/deletion")
    ResponseEntity<List<DeletionOrchestrator.Status>> myDeletions(@AuthenticationPrincipal OidcUser user) {
        var identity = identity(user);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orchestrator.statusForAccount(identity.issuer(), identity.subject()));
    }

    /**
     * Cancel, with no session.
     *
     * <p>This is the endpoint the whole token exists for. The user cannot authenticate —
     * the saga's first step took that away — so the token stands in for the session, and
     * the saga id alone is not enough.
     */
    @PostMapping("/deletion/cancel")
    ResponseEntity<DeletionOrchestrator.Status> cancel(@Valid @RequestBody Cancel request) {
        UUID sagaId = parseSagaId(request.sagaId());
        orchestrator.cancel(sagaId, request.token());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orchestrator.status(sagaId).orElseThrow());
    }

    /**
     * The receipt for a completed deletion.
     *
     * <p>It carries no personal data: a surrogate account id that now points at nothing,
     * the saga that removed the data, which participants confirmed, and the two dates.
     * That is what makes a deletion provable — the deleted rows themselves prove nothing.
     *
     * <p>Authenticated by the gateway secret rather than by a session, because by the time
     * this is worth reading the account it describes no longer exists.
     */
    @GetMapping("/deletion/{sagaId}/receipt")
    ResponseEntity<DeletionRepository.Receipt> receipt(@PathVariable String sagaId,
                                                       @RequestHeader(name = "X-Gateway-Secret", defaultValue = "")
                                                       String presentedSecret) {
        if (gatewaySecret.length == 0 || !MessageDigest.isEqual(gatewaySecret, presentedSecret.getBytes(UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return orchestrator.receipt(parseSagaId(sagaId))
                .map(receipt -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(DeletionOrchestrator.UnknownSagaException.class)
    ResponseEntity<Map<String, String>> unknown(DeletionOrchestrator.UnknownSagaException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(DeletionOrchestrator.DeletionConflictException.class)
    ResponseEntity<Map<String, String>> conflict(DeletionOrchestrator.DeletionConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", exception.getMessage(),
                "sagaId", exception.saga().sagaId().toString(),
                "state", exception.saga().state().name()));
    }

    /**
     * A failed phase 1 is reported as a failure, not as a half-started deletion: by the
     * time this is thrown every participant has been unmarked and the user can sign in
     * again, so from the caller's side nothing happened.
     */
    @ExceptionHandler(DeletionOrchestrator.DeletionFailedException.class)
    ResponseEntity<Map<String, String>> failed(DeletionOrchestrator.DeletionFailedException exception) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", exception.getMessage()));
    }

    private static UUID parseSagaId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No deletion matches that id");
        }
    }

    private static Identity identity(OidcUser user) {
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        String issuer = user.getClaimAsString("iss");
        String subject = user.getSubject();
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return new Identity(issuer, subject);
    }

    private record Identity(String issuer, String subject) {}

    record Started(UUID sagaId, Instant purgeDueAt, String cancellationToken) {}

    record Cancel(@NotBlank String sagaId, @NotBlank String token) {}
}
