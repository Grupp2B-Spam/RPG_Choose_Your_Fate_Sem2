package dk.ek.gruppe2.accountmanager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository
public class AccountProfileRepository {
    private final JdbcClient jdbc;

    AccountProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AccountProfile> find(byte[] issuer, byte[] subject) {
        return jdbc.sql("""
                SELECT account_id, display_name, legacy_account_id
                FROM account_profile
                WHERE oidc_issuer = :issuer AND oidc_subject = :subject
                """)
                .param("issuer", issuer)
                .param("subject", subject)
                .query((row, rowNumber) -> new AccountProfile(
                        row.getString("account_id"), row.getString("display_name"),
                        row.getObject("legacy_account_id", Integer.class)))
                .optional();
    }

    @Transactional
    public AccountProfile saveDisplayName(byte[] issuer, byte[] subject, String displayName) {
        jdbc.sql("""
                INSERT INTO account_profile (oidc_issuer, oidc_subject, display_name)
                VALUES (:issuer, :subject, :displayName)
                ON DUPLICATE KEY UPDATE display_name = :displayName
                """)
                .param("issuer", issuer)
                .param("subject", subject)
                .param("displayName", displayName)
                .update();

        return find(issuer, subject).orElseThrow();
    }

    /**
     * The account aggregate, created if this identity has never had one.
     *
     * <p>A player who never set a display name has no row here, because the profile is
     * optional and must not block anyone from playing. Deletion needs one all the same:
     * the surrogate {@code account_id} is what the deletion receipt is written against,
     * and a receipt that names no account proves nothing. Creating the aggregate at the
     * moment it is deleted reads oddly, and it is still the right moment — it is the first
     * time AccountManager has to have an opinion about this account at all.
     */
    @Transactional
    public AccountProfile ensureProfile(byte[] issuer, byte[] subject) {
        return find(issuer, subject).orElseGet(() -> saveDisplayName(issuer, subject, ""));
    }

    public record AccountProfile(String accountId, String displayName, Integer legacyAccountId) {}
}
