package dk.ek.gruppe2.recapmanager.unit;
import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import dk.ek.gruppe2.recapmanager.support.KeycloakTestTokens;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import static org.assertj.core.api.Assertions.*;
class GatewayIdentityTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void onlyTheVerifiedBearerTokenIsForwarded() {
        SecurityContextHolder.getContext().setAuthentication(KeycloakTestTokens.authentication("42", "USER"));
        assertThat(GatewayIdentity.outgoingHttpHeaders()).containsExactlyEntriesOf(
                java.util.Map.of("Authorization", "Bearer verified-test-token-42"));
    }
    @Test void ownershipUsesTheVerifiedSubjectWithoutACustomClaim() {
        var identity = KeycloakTestTokens.authentication("8c91237f-a039-40cf-8233-4488542f0ae7", "USER");
        assertThat(GatewayIdentity.subject(identity)).isEqualTo("8c91237f-a039-40cf-8233-4488542f0ae7");
        assertThatThrownBy(() -> GatewayIdentity.subject(null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(GatewayIdentity::outgoingHttpHeaders).isInstanceOf(AccessDeniedException.class);
    }
}
