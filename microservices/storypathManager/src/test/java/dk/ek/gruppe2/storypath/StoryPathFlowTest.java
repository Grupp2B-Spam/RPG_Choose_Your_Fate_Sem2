package dk.ek.gruppe2.storypath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(StoryPathFlowTest.Infrastructure.class)
class StoryPathFlowTest {
    private static final String ISSUER = "https://issuer.example/realms/story";
    private static final String AUDIENCE = "storypathmanager";
    private static final String QUEUE = "storypathmanager.history";
    private static final String QUERY = """
            query History($character: ID!, $after: ID!, $snapshot: ID, $limit: Int!) {
              storyPath(characterId: $character, afterSequence: $after, snapshotSequence: $snapshot, limit: $limit) {
                characterId snapshotSequence hasMore
                choices { sequence eventId choiceId sceneId sceneVersion occurredAt beat destinationSceneId }
              }
            }
            """;

    private static RSAKey signingKey;
    private static HttpServer jwks;

    @Autowired JdbcClient db;
    @Autowired RabbitTemplate rabbit;
    @Autowired ObjectMapper json;
    @Autowired ChoiceHistory choiceHistory;
    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", request -> {
            byte[] body = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(200, body.length);
            try (var output = request.getResponseBody()) {
                output.write(body);
            }
        });
        jwks.start();
        registry.add("storypath.security.issuer", () -> ISSUER);
        registry.add("storypath.security.jwk-set-uri", () -> "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void stopJwks() {
        if (jwks != null) {
            jwks.stop(0);
        }
    }

    @Test
    void logsRabbitDeliveriesAndRestrictsGraphqlToTheOwner() throws Exception {
        String character = "hero-ownership";
        bind(character, "alice");
        String eventId = UUID.randomUUID().toString();
        String original = event(eventId, character, "42", "2026-11-17T13:42:01.284Z", "\"forest\"");
        publish(original);
        publish(original);
        publish(event(eventId, character, "different-choice", "2026-11-17T13:42:01.284Z", "\"forest\""));
        publish("{\"eventType\":\"wrong\"}");

        var conflict = rabbit.receive(QUEUE + ".dead", 20_000);
        var invalid = rabbit.receive(QUEUE + ".dead", 20_000);
        assertThat(conflict).isNotNull();
        assertThat(invalid).isNotNull();
        assertThat(json.readTree(conflict.getBody()).at("/payload/choiceId").stringValue()).isEqualTo("different-choice");
        assertThat(json.readTree(invalid.getBody()).at("/eventType").stringValue()).isEqualTo("wrong");
        assertThat(request(null, character, "0", null, 100).statusCode()).isEqualTo(401);
        assertThat(request(token("alice", "wrong-audience"), character, "0", null, 100).statusCode()).isEqualTo(401);
        assertThat(response(request(token("ALICE", AUDIENCE), character, "0", null, 100))
                .at("/errors/0/extensions/code").asText()).isEqualTo("FORBIDDEN");
        JsonNode history = page(token("alice", AUDIENCE), character, "0", null, 100);
        assertThat(history.at("/choices").size()).isEqualTo(1);
        assertThat(history.at("/choices/0/eventId").asText()).isEqualTo(eventId);
        assertThat(history.at("/choices/0/choiceId").asText()).isEqualTo("42");
        assertThat(history.at("/choices/0/sceneVersion").asText()).isEqualTo("7");
        assertThat(history.at("/choices/0/beat").asText()).isEqualTo("You chose a path.");
        assertThat(history.at("/snapshotSequence").asText()).isEqualTo("1");
    }

    @Test
    void concurrentWritesAllocateDistinctCharacterSequences() throws Exception {
        String character = "hero-concurrency";
        bind(character, "alice");
        var writes = IntStream.rangeClosed(1, 8).mapToObj(index -> (Callable<Void>) () -> {
            var message = event(UUID.randomUUID().toString(), character, "choice-" + index,
                    "2026-11-17T13:42:01Z", "\"forest\"");
            choiceHistory.record(ChoiceEvent.parse(json.readTree(message)));
            return null;
        }).toList();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var write : pool.invokeAll(writes)) {
                write.get();
            }
        }
        JsonNode history = page(token("alice", AUDIENCE), character, "0", null, 100);
        assertThat(history.at("/choices").valueStream().map(choice -> choice.path("sequence").stringValue()))
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
    }

    @Test
    void pagesKeepTheirSnapshotAndTheNextReadFindsLateEvents() throws Exception {
        String character = "hero-pagination";
        bind(character, "alice");
        String token = token("alice", AUDIENCE);
        assertThat(page(token, character, "0", null, 1).at("/snapshotSequence").asText()).isEqualTo("0");

        publish(event(UUID.randomUUID().toString(), character, "first", "2026-11-17T13:42:01Z", "\"forest\""));
        publish(event(UUID.randomUUID().toString(), character, "second", "2026-11-17T13:42:02Z", "\"forest\""));
        awaitSequence(character, 2);
        JsonNode firstPage = page(token, character, "0", null, 1);
        assertThat(firstPage.at("/choices/0/sequence").asText()).isEqualTo("1");
        assertThat(firstPage.at("/hasMore").booleanValue()).isTrue();
        assertThat(firstPage.at("/snapshotSequence").asText()).isEqualTo("2");

        publish(event(UUID.randomUUID().toString(), character, "late", "2026-11-17T13:41:59Z", "null"));
        awaitSequence(character, 3);
        JsonNode secondPage = page(token, character, "1", "2", 1);
        assertThat(secondPage.at("/choices/0/choiceId").asText()).isEqualTo("second");
        assertThat(secondPage.at("/hasMore").booleanValue()).isFalse();
        JsonNode additions = page(token, character, "2", null, 1);
        assertThat(additions.at("/choices/0/sequence").asText()).isEqualTo("3");
        assertThat(additions.at("/choices/0/choiceId").asText()).isEqualTo("late");
        assertThat(additions.at("/choices/0/destinationSceneId").isNull()).isTrue();
        assertThat(page(token, character, "3", null, 1).at("/choices").size()).isZero();
        assertThat(response(request(token, character, "4", null, 1))
                .at("/errors/0/extensions/classification").asText()).isEqualTo("BAD_REQUEST");
    }

    private void bind(String character, String subject) {
        db.sql("INSERT INTO character_owner (character_id, issuer, subject) VALUES (:id, :issuer, :subject)")
                .param("id", character).param("issuer", ISSUER).param("subject", subject).update();
    }

    private void awaitSequence(String character, long sequence) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(db.sql("""
                SELECT last_sequence FROM character_journey WHERE character_id = :character
                """).param("character", character).query(Long.class).optional()).contains(sequence));
    }

    private static String event(String id, String character, String choice, String timestamp, String destinationJson) {
        return """
                {"eventId":"%s","eventType":"player-choice.made","occurredAt":"%s","schemaVersion":1,
                 "payload":{"characterId":"%s","sceneId":17,"sceneVersion":7,"choiceId":"%s",
                            "choiceLabel":"Choose a path","beat":"You chose a path.","destinationSceneId":%s}}
                """.formatted(id, timestamp, character, choice, destinationJson);
    }

    private void publish(String event) {
        rabbit.send(ChoiceConsumer.EXCHANGE, ChoiceConsumer.ROUTING_KEY,
                MessageBuilder.withBody(event.getBytes(StandardCharsets.UTF_8))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build());
    }

    private static String token(String subject, String audience) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer(ISSUER).audience(audience)
                .claim("typ", "Bearer").expirationTime(Date.from(Instant.now().plusSeconds(120))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        token.sign(new RSASSASigner(signingKey));
        return token.serialize();
    }

    private HttpResponse<String> request(String token, String character, String after,
                                         String snapshot, int limit) throws IOException, InterruptedException {
        var variables = new HashMap<String, Object>(Map.of("character", character, "after", after, "limit", limit));
        if (snapshot != null) {
            variables.put("snapshot", snapshot);
        }
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/graphql"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query", QUERY, "variables", variables))));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode response(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private JsonNode page(String token, String character, String after, String snapshot, int limit) throws Exception {
        var body = response(request(token, character, after, snapshot, limit));
        assertThat(body.has("errors")).as(body.toString()).isFalse();
        return body.at("/data/storyPath");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Infrastructure {
        @Bean
        @ServiceConnection
        MySQLContainer database() {
            return new MySQLContainer(DockerImageName.parse("mysql:9.5.0")).withDatabaseName("storypath");
        }

        @Bean
        @ServiceConnection
        RabbitMQContainer broker() {
            return new RabbitMQContainer(DockerImageName.parse("rabbitmq:4-management-alpine"));
        }
    }
}
