package dk.ek.gruppe2.ttsmanager.integration;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual Flyway/Boot integration; H2 exercises the portable speech-job migration without providers. */
class TtsMigrationsIT {
    @Test void newMetadataVaultMigratesAndSecondStartupDoesNotRepeatTheMigration() {
        checkVault(false);
    }

    @Test void existingMetadataVaultKeepsItsReadyAudioIdentityAndGenerationState() {
        checkVault(true);
    }

    private void checkVault(boolean existingVault) {
        var datasource = new DriverManagerDataSource("jdbc:h2:mem:tts_migration_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(datasource);
        String hash = "a".repeat(64);
        if (existingVault) {
            // The original initializer remains an immutable description of a pre-Flyway vault.
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(datasource);
            jdbc.update("INSERT INTO speech_job (content_hash, text, voice_id, model, output_format, state, attempts, "
                    + "created_at, updated_at) VALUES (?, 'Saved speech', 'saved-voice', 'saved-model', 'mp3_44100_128', "
                    + "'READY', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", hash);
        }
        var application = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withBean(DataSource.class, () -> datasource);
        try {
            application.run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(Flyway.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE version='1' AND success=TRUE", Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE type='BASELINE' AND version='0'", Integer.class)).isEqualTo(existingVault ? 1 : 0);
                if (!existingVault) assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM speech_job", Integer.class)).isZero();
            });
            application.run(context -> {
                assertThat(context).hasNotFailed();
                var flyway = context.getBean(Flyway.class);
                flyway.validate();
                assertThat(flyway.info().pending()).isEmpty();
                assertThat(flyway.migrate().migrationsExecuted).isZero();
                if (existingVault) {
                    var job = jdbc.queryForMap("SELECT * FROM speech_job WHERE content_hash=?", hash);
                    assertThat(job).containsEntry("text", "Saved speech").containsEntry("voice_id", "saved-voice")
                            .containsEntry("model", "saved-model").containsEntry("output_format", "mp3_44100_128")
                            .containsEntry("state", "READY").containsEntry("attempts", 1);
                }
            });
        } finally {
            jdbc.execute("SHUTDOWN");
        }
    }
}
