package dk.ek.gruppe2.ttsmanager.connection;

import dk.ek.gruppe2.ttsmanager.config.SpeechServer;
import dk.ek.gruppe2.ttsmanager.controller.SpeechGraphQlController;
import dk.ek.gruppe2.ttsmanager.support.WorkflowFixture;
import com.linecorp.armeria.server.Server;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class SpeechServerCT {
    private WorkflowFixture f;
    private Server server;
    private HttpClient http;
    private dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens keys;
    private String accessToken;
    private final JsonMapper json = JsonMapper.builder().build();
    @BeforeEach void start() {
        f = new WorkflowFixture();
        keys = new dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens();
        accessToken = keys.token("42", "USER");
        var security = new dk.ek.gruppe2.ttsmanager.security.InternalSecurity(keys.decoder(),
                new dk.ek.gruppe2.ttsmanager.config.KeycloakConfiguration().jwtAuthenticationConverter(keys.properties()), "delivery-token");
        server = SpeechServer.build(0, new SpeechGraphQlController(f.lookup, f.policy, security, json), f.events);
        server.start().join(); http = HttpClient.newHttpClient();
    }
    @AfterEach void stop() { http.close(); server.stop().join(); keys.close(); }
    private HttpRequest.Builder request(String text, int wait) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.activeLocalPort() + "/graphql"))
                .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "query", "mutation GetOrCreateSpeech($text:String!,$waitMillis:Int!){getOrCreateSpeech(text:$text,waitMillis:$waitMillis){contentHash status audioUrl}}",
                        "operationName", "GetOrCreateSpeech", "variables", Map.of("text", text, "waitMillis", wait)))));
    }
    private JsonNode lookup(String text, int wait) throws Exception {
        var response = http.send(request(text, wait).header("Authorization", "Bearer " + accessToken).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }
    @Test void graphQlMissThenHttpQueueDeliveryThenGraphQlHitReuseOneAudioIdentity() throws Exception {
        var pending = lookup(f.spec.text(), 0);
        assertThat(pending.has("errors")).isFalse();
        assertThat(pending.path("data").path("getOrCreateSpeech").path("status").asString()).isEqualTo("PENDING");
        assertThat(f.publications).containsExactly(f.spec);
        assertThat(event("delivery-token", f.eventJson()).statusCode()).isEqualTo(204);
        assertThat(event("delivery-token", f.eventJson()).statusCode()).isEqualTo(204);
        var envelope = lookup(f.spec.text(), 0);
        assertThat(envelope.has("errors")).isFalse();
        var ready = envelope.path("data").path("getOrCreateSpeech");
        assertThat(ready.path("status").asString()).isEqualTo("READY");
        assertThat(ready.path("contentHash").asString()).isEqualTo(f.spec.contentHash());
        assertThat(ready.path("audioUrl").asString()).contains(f.spec.contentHash());
        assertThat(f.providerCalls).hasValue(1);
    }
    @Test void invalidTextAndWaitReturnGraphQlErrorsWithoutWork() throws Exception {
        for (var invalid : List.of(lookup(" ", 0), lookup(f.spec.text(), 5001))) {
            assertThat(invalid.path("errors").get(0).path("extensions").path("code").asString()).isEqualTo("BAD_USER_INPUT");
        }
        assertNoWork();
    }
    @Test void missingInvalidOrDuplicateBearerHeadersCannotPublishWork() throws Exception {
        for (var headers : List.of(new String[]{}, new String[]{"X-Gateway-Secret", "caller-token"},
                new String[]{"Authorization", "Bearer wrong-token"},
                new String[]{"Authorization", "Bearer " + accessToken, "Authorization", "Bearer " + accessToken})) {
            var builder = request(f.spec.text(), 0);
            for (int i=0; i<headers.length; i+=2) builder.header(headers[i], headers[i+1]);
            assertThat(http.send(builder.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        }
        assertNoWork();
    }
    @Test void signedTokenWithoutAnApplicationRoleCannotPublishWork() throws Exception {
        var response = http.send(request(f.spec.text(), 0).header("Authorization", "Bearer " + keys.token("42", "OTHER")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(403);
        assertNoWork();
    }
    @Test void unsupportedGraphQlFieldsAreRejectedBeforeGeneration() throws Exception {
        var builder = request(f.spec.text(), 0).header("Authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query",
                        "mutation{getOrCreateSpeech(text:\"A journey\",waitMillis:0,voiceId:\"caller choice\"){status}}"))));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(response.body()).path("errors").isEmpty()).isFalse();
        assertNoWork();
    }
    @Test void accountCredentialCannotImpersonateEventDelivery() throws Exception {
        assertThat(event("caller-token", f.eventJson()).statusCode()).isEqualTo(401); assertNoWork();
    }
    @Test void emptyEventTextCannotTriggerGeneration() throws Exception {
        assertThat(event("delivery-token", f.eventJson().replace("A journey", " ")).statusCode()).isEqualTo(400); assertNoWork();
    }
    private void assertNoWork() {
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM speech_job", Integer.class)).isZero();
        assertThat(f.publications).isEmpty(); assertThat(f.providerCalls).hasValue(0);
    }
    private HttpResponse<String> event(String token, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.activeLocalPort() + "/events/recap"))
                .timeout(Duration.ofSeconds(5)).header("X-Event-Secret", token)
                .header("Content-Type", "application/json").header("ce-specversion", "1.0")
                .header("ce-id", "delivery-1").header("ce-source", "/test/rabbitmq").header("ce-type", "dev.knative.rabbitmq.event")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
