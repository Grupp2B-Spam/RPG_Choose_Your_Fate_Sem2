package dk.ek.gruppe2.ttsmanager.connection.live;

import com.rabbitmq.client.AMQP;
import dk.ek.gruppe2.ttsmanager.config.TtsConfiguration;
import dk.ek.gruppe2.ttsmanager.connection.support.LiveSpeechApplication;
import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.core.env.*;
import static org.assertj.core.api.Assertions.*;

/** Real TTS, RabbitMQ, MySQL and MinIO; ElevenLabs is a non-forwarding test HTTP server. */
@Timeout(360)
class SpeechConnectionsLiveIT {
    private LiveSupport live;
    private LiveSpeechApplication application;

    @BeforeEach void connectToRealSpeech() throws Exception {
        live = new LiveSupport();
        live.required("LIVE_TEST_ACCOUNT_ID");
        application = new LiveSpeechApplication(live::value, java.nio.file.Path.of("target"), "");
        // The real application's MySQL startup must use Flyway, not just create speech_job.
        try (var database = live.database(); var statement = database.createStatement();
             var history = statement.executeQuery("SELECT COUNT(*) FROM flyway_schema_history WHERE version='1' AND success=1")) {
            assertThat(history.next()).isTrue();
            assertThat(history.getInt(1)).as("TTS recorded its initial metadata migration once").isEqualTo(1);
        }

    }

    @AfterEach void close() {
        if (application != null) application.close();
        if (live != null) live.close();
    }

    @Test void actualRabbitDeliveryCompletesBeforeAnyGraphQlLookupCanGenerateAudio() throws Exception {
        String text = "Live RabbitMQ speech check " + UUID.randomUUID();
        assertThat(stored(text)).isNull(); // Unique text prevents a cached fixture from proving a false success.
        String exchange = application.exchange();
        String routing = "recap.generated.v2";
        String queue = application.queue();
        String eventId = UUID.randomUUID().toString();
        try (var broker = live.broker(); var publisher = broker.createChannel()) {
            publisher.exchangeDeclarePassive(exchange);
            assertThat(publisher.queueDeclarePassive(queue).getConsumerCount())
                    .as("A real TTS consumer or queue-to-HTTP delivery component must be running").isPositive();
            var returned = new AtomicBoolean();
            publisher.addReturnListener((code, reason, name, key, props, body) -> returned.set(true));
            publisher.confirmSelect();
            var properties = new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2)
                    .messageId(eventId).type("RecapGenerated").build();
            publisher.basicPublish(exchange, routing, true, properties,
                    live.json.writeValueAsBytes(event(eventId, text)));
            publisher.waitForConfirmsOrDie(3000);
            assertThat(returned).as("The real event was routed to a consumer queue").isFalse();
        }
        // Observe actual worker progress through its real metadata vault. Do not call GetOrCreate yet:
        // otherwise its fallback publication could hide a broken RecapGenerated queue connection.
        var generated = awaitReady(text);
        verifyCachedGraphQlAndDownload(text, generated);
    }

    @Test void authenticatedHttpEventDeliveryGeneratesAndDuplicateDeliveryReusesTheAudio() throws Exception {
        String text = "Live HTTP event speech check " + UUID.randomUUID();
        String eventId = UUID.randomUUID().toString();
        assertThat(stored(text)).isNull();
        deliver(eventId, text);
        var generated = stored(text);
        assertThat(generated).as("204 is returned only after the actual event work completed").isNotNull();
        assertThat(generated.state()).isEqualTo("READY");
        deliver(eventId, text);
        assertThat(stored(text)).as("A completed duplicate must not restart generation or alter job metadata")
                .isEqualTo(generated);
        verifyCachedGraphQlAndDownload(text, generated);
    }

    private void deliver(String eventId, String text) throws Exception {
        String address = application.url() + "/events/recap";
        var request = HttpRequest.newBuilder(URI.create(address)).timeout(live.timeout())
                .header("X-Event-Secret", live.required("TTS_EVENT_SECRET"))
                .header("Content-Type", "application/json").header("ce-specversion", "1.0")
                .header("ce-id", eventId).header("ce-source", "/live-connection-tests")
                .header("ce-type", "dev.knative.rabbitmq.event")
                .POST(HttpRequest.BodyPublishers.ofString(live.json.writeValueAsString(event(eventId, text)))).build();
        var response = live.http.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).as("Authenticated TTS HTTP event status").isEqualTo(204);
    }

    private Map<String, Object> event(String eventId, String text) {
        return Map.of("eventId", eventId, "eventType", "RecapGenerated", "eventVersion", 2,
                "occurredAt", Instant.now().toString(), "characterId", Integer.parseInt(live.required("LIVE_TEST_CHARACTER_ID")),
                "requestType", "PATH_SUMMARY", "throughSequence", 1, "summaryVersion", 1, "text", text);
    }

    private Stored awaitReady(String text) throws Exception {
        return live.await("Speech generated from the actual RabbitMQ delivery", () -> {
            try {
                var job = stored(text);
                if (job == null) return null;
                assertThat(job.state()).as("Real speech generation did not exhaust retries").isNotEqualTo("FAILED");
                return "READY".equals(job.state()) ? job : null;
            } catch (java.sql.SQLException failure) { throw new AssertionError("Cannot read the real speech metadata vault", failure); }
        });
    }

    private void verifyCachedGraphQlAndDownload(String text, Stored generated) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(application.url() + "/graphql")).timeout(live.timeout())
                .header("Content-Type", "application/json")
                .header("X-Gateway-Secret", live.required("INTERNAL_GATEWAY_SECRET"))
                .header("X-Account-Manager-Id", live.required("LIVE_TEST_ACCOUNT_ID"))
                .POST(HttpRequest.BodyPublishers.ofString(live.json.writeValueAsString(Map.of(
                        "query", "mutation($text:String!){getOrCreateSpeech(text:$text,waitMillis:0){contentHash status audioUrl}}",
                        "variables", Map.of("text", text))))).build();
        var response = live.http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var envelope = live.json.readTree(response.body());
        assertThat(envelope.has("errors")).isFalse();
        var result = envelope.path("data").path("getOrCreateSpeech");
        assertThat(result.path("status").asString()).isEqualTo("READY");
        assertThat(result.path("contentHash").asString()).isEqualTo(generated.hash()).matches("[0-9a-f]{64}");
        live.downloadAudio(result.path("audioUrl").asString());
        assertThat(application.providerCalls()).as("Actual provider adapter called the test-only ElevenLabs server").isPositive();
        assertThat(stored(text)).as("A real GraphQL cache lookup must not regenerate completed speech").isEqualTo(generated);
    }

    private Stored stored(String text) throws java.sql.SQLException {
        try (var db = live.database(); var query = db.prepareStatement(
                "SELECT content_hash,state,attempts,updated_at FROM speech_job WHERE text=?")) {
            query.setQueryTimeout(3);
            query.setString(1, text);
            try (var result = query.executeQuery()) {
                if (!result.next()) return null;
                var found = new Stored(result.getString(1), result.getString(2), result.getInt(3), result.getTimestamp(4).toInstant());
                assertThat(result.next()).as("Only one synthesis configuration may be active during this live run").isFalse();
                return found;
            }
        }
    }

    private record Stored(String hash, String state, int attempts, Instant updatedAt) {}
}
