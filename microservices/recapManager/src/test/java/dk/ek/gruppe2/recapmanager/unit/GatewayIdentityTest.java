package dk.ek.gruppe2.recapmanager.unit;
import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import static org.assertj.core.api.Assertions.*;
class GatewayIdentityTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void onlyVerifiedAccountIdAndCredentialAreForwardedWithoutRolesOrBrowserTokens() {
        var identity = GatewayIdentity.authenticate("internal", "42", "internal");
        SecurityContextHolder.getContext().setAuthentication(identity);
        var headers = GatewayIdentity.outgoingHttpHeaders();
        assertThat(identity.getName()).isEqualTo("42");
        assertThat(identity.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_USER");
        assertThat(headers.get("X-Gateway-Secret")).isEqualTo("internal");
        assertThat(headers.get("X-Account-Manager-Id")).isEqualTo("42");
        assertThat(headers.containsKey("authorization")).isFalse();
        assertThat(headers.containsKey("x-account-roles")).isFalse();
    }
    @Test void noConfiguredOrIncorrectCredentialCannotAuthenticate() {
        assertThatThrownBy(() -> GatewayIdentity.authenticate("", "42", "")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> GatewayIdentity.authenticate("wrong", "42", "internal")).isInstanceOf(BadCredentialsException.class);
    }
    @Test void legacySubjectsAndMalformedAccountIdsCannotBecomeAccountManagerIdentities() {
        for (String id : java.util.List.of("player-1", "0", "-1", "01", "9223372036854775808", "42,43"))
            assertThatThrownBy(() -> GatewayIdentity.authenticate("internal", id, "internal")).isInstanceOf(AccessDeniedException.class);
    }
}
