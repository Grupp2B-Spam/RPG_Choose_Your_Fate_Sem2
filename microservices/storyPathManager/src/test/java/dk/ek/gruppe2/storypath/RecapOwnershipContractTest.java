package dk.ek.gruppe2.storypath;

import static org.assertj.core.api.Assertions.assertThat;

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

/** Real GraphQL HTTP and JWT/JWKS with a simulated CharacterManager ownership lookup. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:recap-contract;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=false", "spring.rabbitmq.dynamic=false",
        "spring.rabbitmq.listener.simple.auto-startup=false", "logging.level.root=WARN"
})
class RecapOwnershipContractTest {
    private static final String ISSUER = "https://keycloak.example/realms/choose-your-fate";
    private static final String AUDIENCE = "choose-your-fate-api";
    private static final String OWNER = "8c91237f-a039-40cf-8233-4488542f0ae7";
    // Same operation, fields, variables and decimal-string cursors as Recap's production client.
    private static final String QUERY = """
            query GetChoicesAfter($characterId: Int!, $afterSequence: Long!, $pageSize: Int!, $snapshotSequence: Long!) {
              getChoicesAfter(characterId: $characterId, afterSequence: $afterSequence,
                              pageSize: $pageSize, snapshotSequence: $snapshotSequence) {
                characterId ownerSubject snapshotSequence hasMore
                choices { sequence choiceId fromScene toScene description consequence storyWeight }
              }
            }
            """;
    private static RSAKey key;
    private static HttpServer jwks;
    @Autowired JdbcClient db;
    @org.springframework.test.context.bean.override.mockito.MockitoBean CharacterOwnership ownership;
    @Autowired ChoiceHistory history;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("contract-test-key").generate();
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", exchange -> {
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        jwks.start();
        registry.add("storypath.security.issuer", () -> ISSUER);
        registry.add("storypath.security.audience", () -> AUDIENCE);
        registry.add("storypath.security.jwk-set-uri", () -> "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys");
    }

    @AfterAll static void closeKeys() { if (jwks != null) jwks.stop(0); }

    @BeforeEach
    void prepareDatabase() {
        CharacterOwnershipFixture.configure(ownership, db);
        // Test dialect schema only. Production MySQL migrations remain unchanged.
        db.sql("""
                CREATE TABLE IF NOT EXISTS character_journey (
                    character_id VARCHAR(255) PRIMARY KEY, last_sequence BIGINT DEFAULT 0,
                    deletion_state VARCHAR(16) DEFAULT 'ACTIVE' NOT NULL, deletion_saga_id VARCHAR(36))
                """).update();
        db.sql("CREATE TABLE IF NOT EXISTS character_owner (character_id VARCHAR(255) PRIMARY KEY, issuer VARCHAR(1024), subject VARCHAR(255), account_id BIGINT)").update();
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
        bind(701, ISSUER, OWNER);
    }

    @Test
    void consumerContractReturnsKeycloakOwnerOnEmptyAndStableIncrementalPages() throws Exception {
        String bearer = token(OWNER, "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key);
        JsonNode empty = page(send(bearer, "0", "0", Map.of()));
        assertThat(empty.path("ownerSubject").asString()).isEqualTo(OWNER);
        assertThat(empty.path("accountId").isMissingNode()).isTrue();
        assertThat(empty.path("choices").isEmpty()).isTrue();
        record("17"); record("18");
        JsonNode first = page(send(bearer, "0", "0", Map.of()));
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        assertThat(first.path("snapshotSequence").asString()).isEqualTo("2");
        assertThat(first.at("/choices/0/choiceId").asInt()).isEqualTo(17);
        record("19");
        JsonNode second = page(send(bearer, "1", "2", Map.of()));
        assertThat(second.path("ownerSubject").asString()).isEqualTo(OWNER);
        assertThat(second.at("/choices/0/sequence").asString()).isEqualTo("2");
        assertThat(second.path("hasMore").asBoolean()).isFalse();
        JsonNode newer = page(send(bearer, "2", "0", Map.of()));
        assertThat(newer.at("/choices/0/sequence").asString()).isEqualTo("3");
    }

    @Test
    void legacyHeadersCannotAuthenticateOrOverrideAValidatedTokensOwnership() throws Exception {
        Map<String, String> spoof = Map.of("X-Gateway-Secret", "old-secret", "X-Account-Manager-Id", "42");
        assertThat(send(null, "0", "0", spoof).statusCode()).isEqualTo(401);
        var other = token("another-owner", "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key);
        assertForbidden(send(other, "0", "0", spoof));
        var owner = token(OWNER, "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key);
        assertThat(page(send(owner, "0", "0", spoof)).path("ownerSubject").asString()).isEqualTo(OWNER);
    }

    @Test
    void ownershipRequiresTheExactIssuerAndSubjectAndDoesNotGiveAdminsAnOwnershipBypass() throws Exception {
        assertForbidden(send(token(OWNER.toUpperCase(), "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key), "0", "0", Map.of()));
        assertForbidden(send(token("other-admin", "ADMIN", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key), "0", "0", Map.of()));
        db.sql("UPDATE character_owner SET issuer='https://other.example/realm' WHERE character_id='701'").update();
        assertForbidden(send(token(OWNER, "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key), "0", "0", Map.of()));
    }

    @Test
    void numericOnlyLegacyBindingsRemainDeniedUntilATrustedKeycloakBindingExists() throws Exception {
        db.sql("UPDATE character_owner SET issuer=NULL, subject=NULL, account_id=42 WHERE character_id='701'").update();
        assertForbidden(send(token("42", "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key), "0", "0", Map.of()));
    }

    @Test
    void invalidSignatureIssuerAudienceAndExpiredTokensAreRejectedBeforeHistoryIsReturned() throws Exception {
        RSAKey foreignKey = new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate();
        for (String invalid : List.of(
                token(OWNER, "USER", ISSUER, AUDIENCE, Instant.now().minusSeconds(120), key),
                token(OWNER, "USER", "https://wrong.example/realm", AUDIENCE, Instant.now().plusSeconds(120), key),
                token(OWNER, "USER", ISSUER, "wrong-api", Instant.now().plusSeconds(120), key),
                token(OWNER, "USER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), foreignKey))) {
            assertThat(send(invalid, "0", "0", Map.of()).statusCode()).isEqualTo(401);
        }
        assertThat(send(token(OWNER, "OTHER", ISSUER, AUDIENCE, Instant.now().plusSeconds(120), key), "0", "0", Map.of()).statusCode()).isEqualTo(403);
    }

    private void bind(int character, String issuer, String subject) {
        db.sql("INSERT INTO character_owner(character_id,issuer,subject) VALUES (:id,:issuer,:subject)")
                .param("id", Integer.toString(character)).param("issuer", issuer).param("subject", subject).update();
    }

    private void record(String choice) {
        history.record(new ChoiceEvent(UUID.randomUUID().toString(), "2026-12-07T10:00:00Z", "701", "1", 1,
                choice, "Take the road", "You took the road.", "2"));
    }

    private static String token(String subject, String role, String issuer, String audience, Instant expires, RSAKey signingKey) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer(issuer).audience(audience)
                .expirationTime(Date.from(expires)).claim("realm_access", Map.of("roles", List.of(role))).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(signingKey));
        return signed.serialize();
    }

    private HttpResponse<String> send(String bearer, String after, String snapshot, Map<String, String> headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/graphql"))
                .header("Content-Type", "application/json").header("Accept", "application/graphql-response+json, application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("operationName", "GetChoicesAfter", "query", QUERY,
                        "variables", Map.of("characterId", 701, "afterSequence", after, "snapshotSequence", snapshot, "pageSize", 1)))));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode page(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.has("errors")).as(response.body()).isFalse();
        return body.path("data").path("getChoicesAfter");
    }

    private void assertForbidden(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(json.readTree(response.body()).at("/errors/0/extensions/code").asString()).isEqualTo("FORBIDDEN");
    }
}
