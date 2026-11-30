package dk.ek.gruppe2.accountmanager;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping("/api/accounts")
class CurrentIdentityController {
    private final AccountProfileRepository profiles;

    CurrentIdentityController(AccountProfileRepository profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/me")
    ResponseEntity<CurrentIdentity> currentIdentity(@AuthenticationPrincipal OidcUser user) {
        var identity = Identity.from(user);
        var profile = profiles.find(identity.issuerBytes(), identity.subjectBytes()).orElse(null);
        return profileResponse(user, identity, profile);
    }

    @PutMapping("/me")
    ResponseEntity<CurrentIdentity> updateProfile(@AuthenticationPrincipal OidcUser user,
                                                  @Valid @RequestBody UpdateProfile request) {
        var identity = Identity.from(user);
        var profile = profiles.saveDisplayName(identity.issuerBytes(), identity.subjectBytes(),
                request.displayName().strip());
        return profileResponse(user, identity, profile);
    }

    @GetMapping("/csrf")
    ResponseEntity<CsrfToken> csrfToken(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(token);
    }

    private static ResponseEntity<CurrentIdentity> profileResponse(
            OidcUser user, Identity identity, AccountProfileRepository.AccountProfile profile) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CurrentIdentity(
                identity.issuer(), identity.subject(), user.getPreferredUsername(), profile));
    }

    record UpdateProfile(@NotBlank @Size(max = 80) String displayName) {}

    record CurrentIdentity(String issuer, String subject, String username,
                           AccountProfileRepository.AccountProfile profile) {}

    private record Identity(String issuer, String subject) {
        static Identity from(OidcUser user) {
            String issuer = user.getClaimAsString("iss");
            String subject = user.getSubject();
            if (issuer == null || issuer.isBlank() || issuer.getBytes(UTF_8).length > 512
                    || subject == null || subject.isBlank() || subject.getBytes(UTF_8).length > 255) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            }
            return new Identity(issuer, subject);
        }

        byte[] issuerBytes() {
            return issuer.getBytes(UTF_8);
        }

        byte[] subjectBytes() {
            return subject.getBytes(UTF_8);
        }
    }
}
