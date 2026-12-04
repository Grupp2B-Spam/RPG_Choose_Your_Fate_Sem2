package dk.ek.gruppe2.ttsmanager.unit;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class InternalSecurityTest {
    private final InternalSecurity security = new InternalSecurity("internal", "delivery");
    @Test void authenticatedInternalCallerStillNeedsAValidAccountManagerId() {
        assertThatCode(() -> security.requireCaller("internal", "42")).doesNotThrowAnyException();
        for (String id : java.util.List.of("", "player-1", "0", "-1", "01", "9223372036854775808"))
            assertThatThrownBy(() -> security.requireCaller("internal", id)).isInstanceOf(InternalSecurity.Rejected.class);
    }
    @Test void absentOrWrongCredentialCannotAuthenticateAnAccount() {
        assertThatThrownBy(() -> security.requireCaller(null,"42")).isInstanceOf(InternalSecurity.Rejected.class);
        assertThatThrownBy(() -> security.requireCaller("wrong","42")).isInstanceOf(InternalSecurity.Rejected.class);
        assertThatThrownBy(() -> new InternalSecurity("", "").requireCaller("","42")).isInstanceOf(InternalSecurity.Rejected.class);
    }
    @Test void internalAccountCredentialCannotImpersonateHttpEventDelivery() {
        assertThatThrownBy(() -> security.requireEventSender("internal")).isInstanceOf(InternalSecurity.Rejected.class);
        assertThatCode(() -> security.requireEventSender("delivery")).doesNotThrowAnyException();
    }
}
