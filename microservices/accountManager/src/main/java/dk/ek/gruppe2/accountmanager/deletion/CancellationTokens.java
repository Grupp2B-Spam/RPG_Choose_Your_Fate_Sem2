package dk.ek.gruppe2.accountmanager.deletion;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * The way back in after the door has been locked.
 *
 * <p>Phase 1 disables the Keycloak user, so the one person entitled to call the deletion
 * off is the one person who can no longer sign in to do it. The request therefore hands
 * back a token that stands in for the session, and the cancel endpoint accepts it without
 * one.
 *
 * <p>Only the hash is stored. A table of live cancellation tokens would be a table of
 * credentials that each re-enable an account, and the grace period means they sit there
 * for a month.
 */
final class CancellationTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 32;

    private CancellationTokens() {}

    static Token issue() {
        byte[] secret = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(secret);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        return new Token(value, hash(value));
    }

    /** Constant-time: a timing oracle here leaks a credential that unlocks an account. */
    static boolean matches(byte[] storedHash, String presented) {
        return storedHash != null && presented != null && !presented.isBlank()
                && MessageDigest.isEqual(storedHash, hash(presented));
    }

    private static byte[] hash(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", impossible);
        }
    }

    record Token(String value, byte[] hash) {}
}
