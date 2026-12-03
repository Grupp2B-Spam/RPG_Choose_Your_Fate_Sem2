package dk.ek.gruppe2.ttsmanager.security;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
/** Separate internal-account and HTTP event-delivery credentials. */
public final class InternalSecurity {
    public static final class Rejected extends RuntimeException {
        private final boolean authenticated;
        public Rejected(boolean authenticated) { super("Request identity rejected"); this.authenticated = authenticated; }
        public boolean authenticated() { return authenticated; }
    }
    private final String callers;
    private final String events;
    public InternalSecurity(String callers, String events) { this.callers = callers; this.events = events; }
    public void requireCaller(String credential, String accountId) {
        requireSecret(callers, credential);
        if (accountId == null || !accountId.matches("[1-9][0-9]{0,18}")) throw new Rejected(true);
        try { if (Long.parseLong(accountId) <= 0) throw new Rejected(true); }
        catch (NumberFormatException invalid) { throw new Rejected(true); }
    }
    public void requireEventSender(String credential) { requireSecret(events, credential); }
    private void requireSecret(String expected, String presented) {
        if (expected == null || expected.isBlank() || presented == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), presented.getBytes(StandardCharsets.UTF_8))) throw new Rejected(false);
    }
}
