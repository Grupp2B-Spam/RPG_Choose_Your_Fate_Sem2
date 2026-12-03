package dk.ek.gruppe2.recapmanager.unit;
import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import io.grpc.Metadata;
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
        var headers = GatewayIdentity.outgoingMetadata();
        assertThat(identity.getName()).isEqualTo("42");
        assertThat(identity.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_USER");
        assertThat(headers.get(Metadata.Key.of("x-gateway-secret", Metadata.ASCII_STRING_MARSHALLER))).isEqualTo("internal");
        assertThat(headers.get(Metadata.Key.of("x-account-manager-id", Metadata.ASCII_STRING_MARSHALLER))).isEqualTo("42");
        assertThat(headers.containsKey(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER))).isFalse();
        assertThat(headers.containsKey(Metadata.Key.of("x-account-roles", Metadata.ASCII_STRING_MARSHALLER))).isFalse();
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
