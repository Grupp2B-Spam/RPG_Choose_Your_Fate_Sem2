package dk.ek.gruppe2.accountmanager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository
class AccountProfileRepository {
    private final JdbcClient jdbc;

    AccountProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<AccountProfile> find(byte[] issuer, byte[] subject) {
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

    record AccountProfile(String accountId, String displayName, Integer legacyAccountId) {}
}
