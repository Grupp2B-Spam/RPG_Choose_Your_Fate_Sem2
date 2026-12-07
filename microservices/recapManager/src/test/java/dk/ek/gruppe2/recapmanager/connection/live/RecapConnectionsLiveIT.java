package dk.ek.gruppe2.recapmanager.connection.live;

import dk.ek.gruppe2.recapmanager.config.*;
import dk.ek.gruppe2.recapmanager.connection.support.OllamaTestServer;
import dk.ek.gruppe2.recapmanager.speech.*;
import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import dk.ek.gruppe2.recapmanager.storypath.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;

/** Real RecapManager and deployed dependencies; only Ollama is a test HTTP server. */
@Timeout(360)
class RecapConnectionsLiveIT {
    private LiveSupport live;
    private HttpClient storyHttp;
    private String token;
    private String ownerSubject;
    private int characterId;

    @BeforeEach void prepareInternalAccountContext() throws Exception {
        live = new LiveSupport();
        token = live.required("LIVE_TEST_ACCESS_TOKEN");
        ownerSubject = live.required("LIVE_TEST_SUBJECT");
        characterId = Integer.parseInt(live.required("LIVE_TEST_CHARACTER_ID"));
        assertThat(characterId).isPositive();
        var properties = new KeycloakProperties(); properties.setIssuer(live.required("KEYCLOAK_ISSUER_URI"));
        properties.setJwkSetUri(live.required("KEYCLOAK_JWK_SET_URI")); properties.setAudience(live.required("KEYCLOAK_AUDIENCE"));
        var config = new KeycloakConfiguration();
        SecurityContextHolder.getContext().setAuthentication(config.jwtAuthenticationConverter(properties)
                .convert(config.jwtDecoder(properties).decode(token)));
    }

    @AfterEach void close() {
        SecurityContextHolder.clearContext();
        if (storyHttp != null) storyHttp.close();
        if (live != null) live.close();
    }

    @Test void storyPathReturnsTheActualOwnerAndIncrementalHistory() throws Exception {
        var history = history().fetchAfter(characterId, saved().sequence());
        assertThat(history.characterId()).isEqualTo(characterId);
        assertThat(history.ownerSubject()).isEqualTo(ownerSubject);
        // Empty history is valid here: a successful typed response still proves the connection.
        assertThat(history.choices()).isNotNull();
    }

    @Test void httpGenerationPersistsTheSummaryAndPublishesItsActualEvent() throws Exception {
        // Validate downstream observation settings before causing a real summary/provider update.
        for (String name : List.of("LIVE_TEST_TTS_MYSQL_URI", "LIVE_TEST_TTS_MYSQL_USERNAME", "LIVE_TEST_TTS_MYSQL_PASSWORD")) live.required(name);
        var started = java.time.Instant.now().minusSeconds(5);
        var pending = history().fetchAfter(characterId, saved().sequence());
        assertThat(pending.ownerSubject()).isEqualTo(ownerSubject);
        assertThat(pending.choices()).as("Prepare a real unprocessed journey choice for this dedicated test character before each run")
                .isNotEmpty();
        long through = pending.choices().getLast().sequence();
        var tts = ExternalSpeechService.from(live);
        String exchange = tts.exchange();
        String routing = "recap.generated.v2";
        requireEmptyOutbox();
        try (var broker = live.broker(); var observer = broker.createChannel(); var ollama = new OllamaTestServer()) {
            observer.exchangeDeclarePassive(exchange); // Never mask missing application topology.
            assertThat(observer.queueDeclarePassive(tts.queue())
                    .getConsumerCount()).as("Real TTS delivery consumer must be running").isPositive();
            String queue = observer.queueDeclare("", false, true, true, null).getQueue();
            observer.queueBind(queue, exchange, routing);
            try (var application = new RecapLiveApplication(live, ollama.address(), tts)) {
                var request = request(application.endpoint(), false);
                var response = live.http.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).as("RecapManager HTTP status").isEqualTo(200);
                var body = live.json.readTree(response.body());
                String narrative = body.path("response").asString();
                assertThat(narrative).isEqualTo(ollama.narrative());
                assertThat(ollama.calls()).isPositive();
                assertThat(body.path("audioStatus").asString()).isEqualTo("NOT_REQUESTED");
                var persisted = saved();
                assertThat(persisted.summary()).isEqualTo(ollama.narrative());
                assertThat(persisted.sequence()).isGreaterThanOrEqualTo(through);
                var message = live.await("RecapManager's committed RabbitMQ publication", () -> {
                    try {
                        var received = observer.basicGet(queue, true); // Only our exclusive observer queue.
                        if (received == null) return null;
                        var event = live.json.readTree(received.getBody());
                        return event.path("characterId").asInt() == characterId
                                && narrative.equals(event.path("text").asString()) ? received : null;
                    } catch (Exception failure) { throw new AssertionError("Cannot observe the real broker publication", failure); }
                });
                var event = live.json.readTree(message.getBody());
                assertThat(message.getProps().getDeliveryMode()).isEqualTo(2);
                assertThat(message.getProps().getMessageId()).isEqualTo(event.path("eventId").asString());
                assertThat(event.path("eventType").asString()).isEqualTo("RecapGenerated");
                assertThat(event.path("eventVersion").asInt()).isEqualTo(2);
                assertThat(event.path("throughSequence").asLong()).isEqualTo(persisted.sequence());
                assertThat(event.path("requestType").asString()).isEqualTo("PATH_SUMMARY");
                String hash = live.await("TTS consuming the actual RecapManager event before any GraphQL fallback", () -> {
                    try (var db = live.database("LIVE_TEST_TTS_"); var query = db.prepareStatement(
                            "SELECT content_hash,state,created_at FROM speech_job WHERE text=?")) {
                        query.setQueryTimeout(3);
                        query.setString(1, narrative);
                        try (var row = query.executeQuery()) {
                            if (!row.next()) return null;
                            assertThat(row.getTimestamp(3).toInstant()).as("Use a dedicated character with uncached narration for this test")
                                    .isAfterOrEqualTo(started);
                            assertThat(row.getString(2)).as("Real queued speech generation did not exhaust retries").isNotEqualTo("FAILED");
                            return "READY".equals(row.getString(2)) ? row.getString(1) : null;
                        }
                    } catch (java.sql.SQLException failure) { throw new AssertionError("Cannot observe actual TTS completion", failure); }
                });
                // A second HTTP request uses the application's actual GraphQL wiring, after queue delivery is proven.
                int callsBefore = ollama.calls();
                var cached = live.http.send(request(application.endpoint(), true), HttpResponse.BodyHandlers.ofString());
                assertThat(cached.statusCode()).isEqualTo(200);
                var lookup = live.json.readTree(cached.body());
                assertThat(lookup.path("response").asString()).isEqualTo(narrative);
                assertThat(lookup.path("audioStatus").asString()).isEqualTo("READY");
                assertThat(lookup.path("contentHash").asString()).isEqualTo(hash);
                assertThat(ollama.calls()).as("No model call for unchanged history").isEqualTo(callsBefore);
                live.downloadAudio(lookup.path("audioUrl").asString());
            }
        }
    }

    private HttpRequest request(String address, boolean audio) {
        return HttpRequest.newBuilder(URI.create(address)).timeout(live.timeout())
                .header("Authorization", "Bearer " + token)
                .header("X-API-VERSION", "2")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(live.json.writeValueAsString(Map.of(
                        "characterId", characterId, "requestType", "PATH_SUMMARY", "audio", audio)))).build();
    }

    private void requireEmptyOutbox() throws Exception {
        try (var db = live.database(); var tables = db.getMetaData().getTables(db.getCatalog(), null, "recap_event_outbox", null)) {
            if (!tables.next()) return; // The real app creates its additive outbox schema on startup.
            try (var query = db.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM recap_event_outbox")) {
                rows.next();
                assertThat(rows.getLong(1)).as("Use an isolated test vault with no unrelated pending publications").isZero();
            }
        }
    }

    @Test void recapProductionGraphQlClientReceivesCompletedSpeechFromTheRealTtsService() throws Exception {
        requireEmptyOutbox();
        var tts = ExternalSpeechService.from(live);
        try (var ollama = new OllamaTestServer(); var application = new RecapLiveApplication(live, ollama.address(), tts)) {
            var client = application.speechClient();
            var request = new SpeechRequest("Live RecapManager GraphQL speech check " + UUID.randomUUID(), 2000);
            var result = live.await("Real TTS generation after RecapManager GraphQL request", () -> {
                var reply = client.getOrCreate(request);
                assertThat(reply.getStatus()).as("Real speech job did not fail").isNotEqualTo(SpeechStatus.FAILED);
                return reply.getStatus() == SpeechStatus.READY ? reply : null;
            });
            assertThat(result.getContentHash()).matches("[0-9a-f]{64}");
            live.downloadAudio(result.getAudioUrl());
            assertThat(ollama.calls()).as("Speech-only scenario does not invoke a model").isZero();
        }
    }

    private GraphQlJourneyHistoryClient history() {
        var properties = new StoryPathProperties();
        properties.setUrl(live.required("STORYPATH_GRAPHQL_URL"));
        storyHttp = HttpClient.newHttpClient();
        return new GraphQlJourneyHistoryClient(storyHttp, properties, live.json);
    }

    private Saved saved() throws Exception {
        try (var db = live.database(); var query = db.prepareStatement(
                "SELECT summary,last_processed_sequence FROM character_path WHERE character_id=? AND request_type='PATH_SUMMARY'")) {
            query.setQueryTimeout(3);
            query.setInt(1, characterId);
            try (var result = query.executeQuery()) {
                return result.next() ? new Saved(result.getString(1), result.getLong(2)) : new Saved(null, 0);
            }
        }
    }

    private record Saved(String summary, long sequence) {}
}
