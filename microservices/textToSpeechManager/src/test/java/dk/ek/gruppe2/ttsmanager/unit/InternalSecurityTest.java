package dk.ek.gruppe2.ttsmanager.unit;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.config.*;
import dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class InternalSecurityTest {
    @Test void validTokenStillRequiresAnApplicationRoleAndCannotAuthenticateEvents() {
        var converter = new KeycloakConfiguration().jwtAuthenticationConverter(new KeycloakProperties());
        var user = new InternalSecurity(token -> KeycloakTestTokens.authentication("42", "USER").getToken(), converter, "delivery");
        assertThatCode(() -> user.requireCaller("Bearer test-token")).doesNotThrowAnyException();
        assertThatThrownBy(() -> user.requireCaller("old-secret")).isInstanceOf(InternalSecurity.Rejected.class);
        var other = new InternalSecurity(token -> KeycloakTestTokens.authentication("42", "OTHER").getToken(), converter, "delivery");
        assertThatThrownBy(() -> other.requireCaller("Bearer test-token")).isInstanceOf(InternalSecurity.Rejected.class)
                .satisfies(error -> assertThat(((InternalSecurity.Rejected)error).authenticated()).isTrue());
        assertThatThrownBy(() -> user.requireEventSender("test-token")).isInstanceOf(InternalSecurity.Rejected.class);
        assertThatCode(() -> user.requireEventSender("delivery")).doesNotThrowAnyException();
    }
}
