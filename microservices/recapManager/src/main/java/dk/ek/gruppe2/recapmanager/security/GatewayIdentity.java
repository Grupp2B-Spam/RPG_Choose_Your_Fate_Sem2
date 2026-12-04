package dk.ek.gruppe2.recapmanager.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** An AccountManager ID asserted by an authenticated internal caller, never by a browser. */
public final class GatewayIdentity extends AbstractAuthenticationToken {
    private final String accountId;
    private final String internalSecret;
    private GatewayIdentity(String accountId, String internalSecret) {
        super(List.of(new SimpleGrantedAuthority("ROLE_USER")));
        this.accountId = accountId;
        this.internalSecret = internalSecret;
        super.setAuthenticated(true);
    }
    public static GatewayIdentity authenticate(String presented, String accountId, String expected) {
        if (expected == null || expected.isBlank() || presented == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), presented.getBytes(StandardCharsets.UTF_8)))
            throw new BadCredentialsException("Internal caller credential required");
        if (!validAccountId(accountId)) throw new AccessDeniedException("A verified AccountManager ID is required");
        return new GatewayIdentity(accountId, expected);
    }
    public static boolean validAccountId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) return false;
        try { return Long.parseLong(value) > 0; }
        catch (NumberFormatException invalid) { return false; }
    }
    @Override public String getPrincipal() { return accountId; }
    @Override public Object getCredentials() { return null; }
    @Override public void setAuthenticated(boolean authenticated) {
        if (authenticated) throw new IllegalArgumentException("Use authenticated internal identity creation");
        super.setAuthenticated(false);
    }
    public static Map<String, String> outgoingHttpHeaders() {
        var identity = currentIdentity();
        return Map.of("X-Gateway-Secret", identity.internalSecret, "X-Account-Manager-Id", identity.accountId);
    }
    private static GatewayIdentity currentIdentity() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof GatewayIdentity identity) || !identity.isAuthenticated())
            throw new AccessDeniedException("Authenticated internal account context required");
        return identity;
    }
}
