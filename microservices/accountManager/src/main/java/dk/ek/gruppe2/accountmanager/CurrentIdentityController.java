package dk.ek.gruppe2.accountmanager;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.annotation.RegisteredOAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping("/api/accounts")
class CurrentIdentityController {
    private final AccountProfileRepository profiles;
    private final byte[] gatewaySecret;

    CurrentIdentityController(AccountProfileRepository profiles,
                              @Value("${app.gateway.secret}") String gatewaySecret) {
        this.profiles = profiles;
        this.gatewaySecret = gatewaySecret.getBytes(UTF_8);
    }

    /**
     * The session check the gateway makes before it forwards a request.
     *
     * The answer carries the access token, and nothing else. The gateway sets it as a
     * bearer credential on the way in, and the service it reaches validates it in full.
     * No identity header crosses with it: one would be an assertion the receiver cannot
     * check, which is the thing the token exists to avoid.
     *
     * The browser never sees the token. It holds a session cookie, and the token stays
     * on this side of that boundary.
     *
     * Resolving the authorized client also renews an expired access token from the
     * refresh token in the session. Without that, a long-lived session starts handing
     * out tokens the services reject, which looks like a fault in them rather than here.
     */
    @GetMapping("/gateway-session")
    ResponseEntity<Void> checkGatewaySession(@AuthenticationPrincipal OidcUser user,
                                             @RegisteredOAuth2AuthorizedClient("keycloak")
                                             OAuth2AuthorizedClient authorizedClient,
                                             @RequestHeader(name = "X-Gateway-Secret", defaultValue = "")
                                             String presentedSecret) {
        if (gatewaySecret.length == 0 || !MessageDigest.isEqual(gatewaySecret, presentedSecret.getBytes(UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        // A session without a profile is not yet a user of this system. Nothing is read
        // from the profile: the gateway forwards no identity of its own, so the only
        // question here is whether one exists.
        var identity = Identity.from(user);
        profiles.find(identity.issuerBytes(), identity.subjectBytes())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));

        // Null when the refresh token is gone or rejected: the session outlived the
        // grant behind it, so the browser has to sign in again.
        if (authorizedClient == null || authorizedClient.getAccessToken() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .header("X-Access-Token", authorizedClient.getAccessToken().getTokenValue())
                .build();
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
