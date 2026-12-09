package dk.ek.gruppe2.storypath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * StoryPathManager's three saga steps, over real GraphQL HTTP with real token validation.
 *
 * <p>The point of the flag is that a flagged history is gone as far as anyone can tell,
 * so the tests that matter are the ones where the owner asks for their own history and is
 * refused, and where a choice event arriving for a flagged character does not quietly
 * land in it.
 *
 * <p>No Docker: H2 in MySQL mode with the test dialect schema, and a local JWKS server.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:journey-deletion;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=false", "spring.rabbitmq.dynamic=false",
        "spring.rabbitmq.listener.simple.auto-startup=false", "logging.level.root=WARN"
})
class JourneyDeletionContractTest {
    private static final String ISSUER = "https://keycloak.example/realms/choose-your-fate";
    private static final String AUDIENCE = "choose-your-fate-api";
    private static final String OWNER = "8c91237f-a039-40cf-8233-4488542f0ae7";
    private static final String CHARACTER = "701";
    private static final String OTHER_CHARACTER = "702";

    private static final String MUTATION = """
            mutation Deletion($input: DeletionCommand!) {
              %s(input: $input) { sagaId affectedRows characterIds }
            }
            """;
    private static final String HISTORY = """
            query History($characterId: ID!) {
              storyPath(characterId: $characterId) { characterId choices { sequence } }
            }
            """;

    private static RSAKey key;
    private static HttpServer jwks;

    @Autowired JdbcClient db;
    @org.springframework.test.context.bean.override.mockito.MockitoBean CharacterOwnership ownership;
    @Autowired ChoiceHistory history;
    @Autowired JourneyDeletion deletion;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String saga;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("deletion-test-key").generate();
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", exchange -> {
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        jwks.start();
        registry.add("storypath.security.issuer", () -> ISSUER);
        registry.add("storypath.security.audience", () -> AUDIENCE);
        registry.add("storypath.security.jwk-set-uri",
                () -> "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void closeKeys() {
        if (jwks != null) {
            jwks.stop(0);
        }
    }

    @BeforeEach
    void prepareDatabase() {
        CharacterOwnershipFixture.configure(ownership, db);
        // Test dialect schema only; the MySQL migrations are unchanged.
        db.sql("""
                CREATE TABLE IF NOT EXISTS character_journey (
                    character_id VARCHAR(255) PRIMARY KEY, last_sequence BIGINT DEFAULT 0,
                    deletion_state VARCHAR(16) DEFAULT 'ACTIVE' NOT NULL, deletion_saga_id VARCHAR(36))
                """).update();
        db.sql("""
                CREATE TABLE IF NOT EXISTS character_owner (character_id VARCHAR(255) PRIMARY KEY,
                    issuer VARCHAR(1024), subject VARCHAR(255), account_id BIGINT)
                """).update();
        db.sql("""
                CREATE TABLE IF NOT EXISTS player_choice (
                    character_id VARCHAR(255), sequence_no BIGINT, event_id VARCHAR(36) UNIQUE,
                    occurred_at VARCHAR(40), scene_id VARCHAR(255), scene_version BIGINT,
                    choice_id VARCHAR(255), choice_label VARCHAR(1000), beat VARCHAR(1000),
                    destination_scene_id VARCHAR(255), PRIMARY KEY(character_id, sequence_no))
                """).update();
        db.sql("DELETE FROM player_choice").update();
        db.sql("DELETE FROM character_journey").update();
        db.sql("DELETE FROM character_owner").update();

        bind(CHARACTER);
        bind(OTHER_CHARACTER);
        record(CHARACTER, "17");
        record(CHARACTER, "18");
        record(OTHER_CHARACTER, "19");
        saga = UUID.randomUUID().toString();
    }

    @Test
    void aFlaggedHistoryIsRefusedToItsOwnerAndNothingIsDeletedYet() throws Exception {
        JsonNode marked = mutate("markForDeletion", saga, List.of(CHARACTER));

        assertThat(marked.path("affectedRows").asInt()).isOne();
        assertThat(marked.path("characterIds")).singleElement()
                .extracting(JsonNode::asString).isEqualTo(CHARACTER);

        // The owner asks for their own history and is refused, in the same words as a
        // character they do not own: the flag must not become a way to ask whether an
        // account is on its way out.
        assertThat(errorsOf(query(playerToken(), CHARACTER))).isNotEmpty();

        // Their other character is untouched.
        assertThat(dataOf(query(playerToken(), OTHER_CHARACTER)).at("/storyPath/choices")).hasSize(1);

        // Nothing is gone: this is a lock, not a delete.
        assertThat(choiceCount(CHARACTER)).isEqualTo(2);
    }

    @Test
    void aChoiceArrivingForAFlaggedCharacterIsRefusedRatherThanAppended() throws Exception {
        mutate("markForDeletion", saga, List.of(CHARACTER));

        assertThatThrownBy(() -> record(CHARACTER, "20"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pending deletion");

        assertThat(choiceCount(CHARACTER)).isEqualTo(2);
    }

    @Test
    void unmarkingGivesTheHistoryBackUntouched() throws Exception {
        mutate("markForDeletion", saga, List.of(CHARACTER));
        JsonNode released = mutate("unmarkForDeletion", saga, List.of(CHARACTER));

        assertThat(released.path("affectedRows").asInt()).isOne();
        assertThat(dataOf(query(playerToken(), CHARACTER)).at("/storyPath/choices")).hasSize(2);

        // And the character is playable again.
        record(CHARACTER, "21");
        assertThat(choiceCount(CHARACTER)).isEqualTo(3);
    }

    @Test
    void purgingRemovesTheChoicesTheCounterAndTheOwnerRow() throws Exception {
        mutate("markForDeletion", saga, List.of(CHARACTER));
        JsonNode purged = mutate("purgeDeleted", saga, List.of(CHARACTER));

        assertThat(purged.path("affectedRows").asInt()).isPositive();
        assertThat(choiceCount(CHARACTER)).isZero();
        assertThat(journeyCount(CHARACTER)).isZero();
        // character_owner maps a character to a Keycloak subject, so it is personal data
        // and goes with the rest.
        assertThat(ownerCount(CHARACTER)).isZero();

        // The player's other character survived all of it.
        assertThat(choiceCount(OTHER_CHARACTER)).isOne();
        assertThat(ownerCount(OTHER_CHARACTER)).isOne();
    }

    @Test
    void aCharacterWithNoHistoryYetCanStillBeFlaggedAndPurged() throws Exception {
        String fresh = "703";
        JsonNode marked = mutate("markForDeletion", saga, List.of(fresh));

        // There was no counter row, so one was created to hold the lock. Without it the
        // saga would have nothing to mark and a first choice could land later.
        assertThat(marked.path("affectedRows").asInt()).isOne();
        assertThatThrownBy(() -> record(fresh, "22")).isInstanceOf(IllegalArgumentException.class);

        mutate("purgeDeleted", saga, List.of(fresh));
        assertThat(journeyCount(fresh)).isZero();
    }

    @Test
    void oneSagaCannotTakeOrReleaseAnothersCharacters() throws Exception {
        mutate("markForDeletion", saga, List.of(CHARACTER));
        String intruder = UUID.randomUUID().toString();

        assertThat(mutate("markForDeletion", intruder, List.of(CHARACTER)).path("characterIds")).isEmpty();
        assertThat(mutate("unmarkForDeletion", intruder, List.of(CHARACTER)).path("affectedRows").asInt()).isZero();
        assertThat(mutate("purgeDeleted", intruder, List.of(CHARACTER)).path("affectedRows").asInt()).isZero();

        assertThat(deletion.markedCharacterIds(saga)).containsExactly(CHARACTER);
        assertThat(choiceCount(CHARACTER)).isEqualTo(2);
    }

    @Test
    void markingTwiceForTheSameSagaIsHarmless() throws Exception {
        mutate("markForDeletion", saga, List.of(CHARACTER));
        mutate("markForDeletion", saga, List.of(CHARACTER));

        assertThat(deletion.markedCharacterIds(saga)).containsExactly(CHARACTER);
    }

    @Test
    void aPlayerTokenCannotRunTheDeletionSteps() throws Exception {
        var response = send(playerToken(), MUTATION.formatted("markForDeletion"),
                Map.of("input", input(saga, List.of(CHARACTER))));

        assertThat(errorsOf(response)).isNotEmpty();
        assertThat(deletion.markedCharacterIds(saga)).isEmpty();
    }

    @Test
    void theSagaAccountCannotReadAnybodysHistory() throws Exception {
        assertThat(errorsOf(query(sagaToken(), CHARACTER)))
                .as("ACCOUNT_DELETION opens the mutations, not the queries")
                .isNotEmpty();
    }

    @Test
    void aSagaIdThatIsNotAUuidIsRefused() throws Exception {
        var response = send(sagaToken(), MUTATION.formatted("markForDeletion"),
                Map.of("input", input("not-a-uuid", List.of(CHARACTER))));

        assertThat(errorsOf(response)).isNotEmpty();
        assertThat(journeyCount(CHARACTER)).isOne();
        assertThat(deletion.markedCharacterIds("not-a-uuid")).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode mutate(String operation, String sagaId, List<String> characterIds) throws Exception {
        var response = send(sagaToken(), MUTATION.formatted(operation),
                Map.of("input", input(sagaId, characterIds)));
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("errors").isMissingNode() || body.path("errors").isEmpty())
                .as("unexpected GraphQL errors: %s", body.path("errors"))
                .isTrue();
        return body.at("/data/" + operation);
    }

    private static Map<String, Object> input(String sagaId, List<String> characterIds) {
        return Map.of("sagaId", sagaId, "ownerSubject", OWNER, "characterIds", characterIds);
    }

    private HttpResponse<String> query(String bearer, String characterId) throws Exception {
        return send(bearer, HISTORY, Map.of("characterId", characterId));
    }

    private JsonNode dataOf(HttpResponse<String> response) {
        return json.readTree(response.body()).path("data");
    }

    private JsonNode errorsOf(HttpResponse<String> response) {
        return json.readTree(response.body()).path("errors");
    }

    private HttpResponse<String> send(String bearer, String query, Map<String, Object> variables) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/graphql-response+json, application/json");
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        String body = json.writeValueAsString(Map.of("query", query, "variables", variables));
        return http.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String playerToken() throws Exception {
        return token(OWNER, "USER");
    }

    private String sagaToken() throws Exception {
        return token("service-account-account-manager", "ACCOUNT_DELETION");
    }

    private static String token(String subject, String role) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer(ISSUER).audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plusSeconds(120)))
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }

    private void bind(String characterId) {
        db.sql("INSERT INTO character_owner(character_id, issuer, subject) VALUES (:id, :issuer, :subject)")
                .param("id", characterId).param("issuer", ISSUER).param("subject", OWNER).update();
    }

    private void record(String characterId, String choice) {
        history.record(new ChoiceEvent(UUID.randomUUID().toString(), "2026-12-07T10:00:00Z", characterId,
                "1", 1, choice, "Take the road", "You took the road.", "2"));
    }

    private int choiceCount(String characterId) {
        return db.sql("SELECT COUNT(*) FROM player_choice WHERE character_id = :id")
                .param("id", characterId).query(Integer.class).single();
    }

    private int journeyCount(String characterId) {
        return db.sql("SELECT COUNT(*) FROM character_journey WHERE character_id = :id")
                .param("id", characterId).query(Integer.class).single();
    }

    private int ownerCount(String characterId) {
        return db.sql("SELECT COUNT(*) FROM character_owner WHERE character_id = :id")
                .param("id", characterId).query(Integer.class).single();
    }
}
