package dk.ek.gruppe2.ttsmanager.security;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
/** Keycloak bearer authentication for GraphQL; separate credential for HTTP event delivery. */
public final class InternalSecurity {
    public static final class Rejected extends RuntimeException {
        private final boolean authenticated;
        public Rejected(boolean authenticated) { super("Request identity rejected"); this.authenticated = authenticated; }
        public boolean authenticated() { return authenticated; }
    }
    private final JwtDecoder decoder;
    private final JwtAuthenticationConverter converter;
    private final String events;
    public InternalSecurity(JwtDecoder decoder, JwtAuthenticationConverter converter, String events) {
        this.decoder = decoder; this.converter = converter; this.events = events;
    }
    public void requireCaller(String authorization) {
        if (authorization == null || !authorization.matches("(?i)Bearer [A-Za-z0-9._~+/-]+=*")) throw new Rejected(false);
        try {
            var identity = converter.convert(decoder.decode(authorization.substring(7)));
            if (identity == null || identity.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_USER") || a.getAuthority().equals("ROLE_ADMIN")))
                throw new Rejected(true);
        } catch (JwtException invalid) { throw new Rejected(false); }
    }
    public void requireEventSender(String credential) { requireSecret(events, credential); }
    private void requireSecret(String expected, String presented) {
        if (expected == null || expected.isBlank() || presented == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), presented.getBytes(StandardCharsets.UTF_8))) throw new Rejected(false);
    }
}
