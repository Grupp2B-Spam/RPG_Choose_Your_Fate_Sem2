package dk.ek.gruppe2.recapmanager.connection.live;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Real MySQL migration lifecycle; runs only in the explicit live-connections suite. */
@Timeout(120)
class RecapMigrationsLiveIT {
    @Test void emptyVaultMigratesOnceAndSubsequentStartupHasNoPendingChanges() throws Exception {
        checkVault(false);
    }

    @Test void existingVaultPreservesNarrativesAndEventsWhileRetiringNumericOwnership() throws Exception {
        checkVault(true);
    }

    private void checkVault(boolean existingVault) throws Exception {
        try (var live = new LiveSupport(); var admin = live.database()) {
            // Each scenario owns a newly created schema, never the configured application's tables.
            String schema = "recap_migration_" + UUID.randomUUID().toString().replace("-", "");
            try (var statement = admin.createStatement()) { statement.execute("CREATE DATABASE `" + schema + "`"); }
            try {
                String originalUrl = live.required("MYSQL_URI");
                int queryStart = originalUrl.indexOf('?');
                String endpoint = queryStart < 0 ? originalUrl : originalUrl.substring(0, queryStart);
                String query = queryStart < 0 ? "" : originalUrl.substring(queryStart);
                var datasource = new DriverManagerDataSource(
                        endpoint.substring(0, endpoint.lastIndexOf('/') + 1) + schema + query,
                        live.required("MYSQL_USERNAME"), live.required("MYSQL_PASSWORD"));
                var jdbc = new JdbcTemplate(datasource);
                if (existingVault) seedExistingVault(jdbc, datasource);

                var application = new ApplicationContextRunner()
                        .withInitializer(new ConfigDataApplicationContextInitializer())
                        .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                        .withBean(DataSource.class, () -> datasource);
                application.run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(Flyway.class);
                    var flyway = context.getBean(Flyway.class);
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history "
                            + "WHERE version IN ('1','2','3','4','5') AND success=1", Integer.class)).isEqualTo(5);
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='character_path' "
                            + "AND COLUMN_NAME IN ('audio_blob','audioBlob','audio_blob_updated_at')", Integer.class)).isZero();
                    if (existingVault) {
                        assertThat(jdbc.queryForObject("SELECT summary FROM character_path WHERE character_id=1", String.class))
                                .isEqualTo("Preserve this saved narrative");
                        assertThat(jdbc.queryForObject("SELECT last_processed_sequence FROM character_path WHERE character_id=1", Long.class))
                                .isEqualTo(3L);
                        assertThat(jdbc.queryForObject("SELECT version FROM character_path WHERE character_id=1", Long.class))
                                .isEqualTo(7L);
                        assertThat(jdbc.queryForObject("SELECT owner_subject FROM character_ownership WHERE character_id=1", String.class))
                                .isNull();
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recap_event_outbox WHERE id='pending-event'", Integer.class))
                                .isEqualTo(1);
                    }
                });
                // A second Spring startup validates recorded checksums rather than replaying DDL.
                application.run(context -> {
                    assertThat(context).hasNotFailed();
                    var flyway = context.getBean(Flyway.class);
                    flyway.validate();
                    assertThat(flyway.info().pending()).isEmpty();
                    assertThat(flyway.migrate().migrationsExecuted).isZero();
                });
            } finally {
                // Only this test's generated schema may be removed.
                if (!schema.matches("recap_migration_[0-9a-f]{32}")) throw new IllegalStateException("Invalid test schema");
                try (var statement = admin.createStatement()) { statement.execute("DROP DATABASE `" + schema + "`"); }
            }
        }
    }

    private void seedExistingVault(JdbcTemplate jdbc, DataSource datasource) throws Exception {
        String initializer = new ClassPathResource("01_schema_recap_vault.sql").getContentAsString(StandardCharsets.UTF_8);
        // Use the historical DDL without its hardcoded USE/CREATE SCHEMA statements.
        jdbc.execute(initializer.substring(initializer.indexOf("CREATE TABLE")));
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_recap_outbox.sql"),
                new ClassPathResource("db/migration/V3__create_character_ownership.sql")).execute(datasource);
        jdbc.update("INSERT INTO character_path (character_id, request_type, last_processed_sequence, version, summary, audio_blob) "
                + "VALUES (1, 'PATH_SUMMARY', 3, 7, 'Preserve this saved narrative', ?)", new byte[]{1, 2, 3});
        jdbc.update("INSERT INTO character_ownership (character_id, account_id) VALUES (1, '42')");
        jdbc.update("INSERT INTO recap_event_outbox (id, payload, created_at, next_attempt_at) "
                + "VALUES ('pending-event', '{}', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
    }
}
