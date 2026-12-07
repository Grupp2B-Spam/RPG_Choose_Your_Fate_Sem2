package dk.ek.gruppe2.ttsmanager.connection;

import dk.ek.gruppe2.ttsmanager.config.SpeechServer;
import dk.ek.gruppe2.ttsmanager.config.SpeechGraphQlConfiguration;
import dk.ek.gruppe2.ttsmanager.config.KeycloakConfiguration;
import dk.ek.gruppe2.ttsmanager.controller.SpeechGraphQlController;
import dk.ek.gruppe2.ttsmanager.controller.SpeechMutationResolver;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;
import dk.ek.gruppe2.ttsmanager.support.WorkflowFixture;
import dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens;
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
    private InternalSecurity security;
    private KeycloakTestTokens keys;
    private String accessToken;
    private final JsonMapper json = JsonMapper.builder().build();
    @BeforeEach void start() {
        f = new WorkflowFixture();
        keys = new KeycloakTestTokens();
        accessToken = keys.token("42", "USER");
        security = new InternalSecurity(keys.decoder(),
                new KeycloakConfiguration().jwtAuthenticationConverter(keys.properties()), "delivery-token");
        startServer(f.lookup);
        http = HttpClient.newHttpClient();
    }
    private void startServer(SpeechLookup lookup) {
        var graphql = new SpeechGraphQlConfiguration().speechGraphQlService(new SpeechMutationResolver(lookup, f.policy));
        server = SpeechServer.build(0, new SpeechGraphQlController(graphql, security), f.events);
        server.start().join();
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
        assertRejected(401);
        assertRejected(401, "X-Gateway-Secret", "caller-token", "X-Account-Manager-Id", "42");
        assertRejected(401, "Authorization", "Bearer caller-token", "X-Account-Manager-Id", "42");
        assertRejected(401, "Authorization", "Bearer " + accessToken,
                "Authorization", "Bearer " + accessToken);
        assertNoWork();
    }

    @Test void signedTokenWithoutAnApplicationRoleCannotPublishWork() throws Exception {
        assertRejected(403, "Authorization", "Bearer " + keys.token("42", "OTHER"));
        assertNoWork();
    }

    private void assertRejected(int expectedStatus, String... headers) throws Exception {
        var builder = request(f.spec.text(), 0);
        if (headers.length != 0) {
            builder.headers(headers);
        }
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
    }
    @Test void unsupportedGraphQlFieldsAreRejectedBeforeGeneration() throws Exception {
        var builder = request(f.spec.text(), 0).header("Authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query",
                        "mutation{getOrCreateSpeech(text:\"A journey\",waitMillis:0,voiceId:\"caller choice\"){status}}"))));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(response.body()).path("errors").isEmpty()).isFalse();
        assertNoWork();
    }
    @Test void selectedOperationAliasesAndFragmentsStillResolveOneSpeechJob() throws Exception {
        var body = Map.of("query", """
                mutation Unselected {
                  getOrCreateSpeech(text: "Must not generate", waitMillis: 0) { status }
                }
                mutation Selected($text: String!) {
                  narration: getOrCreateSpeech(text: $text, waitMillis: 0) { ...AudioFields }
                }
                fragment AudioFields on SpeechResult { contentHash status }
                """, "operationName", "Selected", "variables", Map.of("text", f.spec.text()));
        var response = sendGraphQl(json.writeValueAsString(body));
        assertThat(response.statusCode()).isEqualTo(200);
        var envelope = json.readTree(response.body());
        assertThat(envelope.has("errors")).isFalse();
        var narration = envelope.path("data").path("narration");
        assertThat(narration.path("contentHash").asString()).isEqualTo(f.spec.contentHash());
        assertThat(narration.path("status").asString()).isEqualTo("PENDING");
        assertThat(narration.has("audioUrl")).isFalse();
        assertThat(f.publications).containsExactly(f.spec);
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM speech_job", Integer.class)).isEqualTo(1);
    }

    @Test void invalidGraphQlVariablesCannotCreateSpeechJobs() throws Exception {
        String mutation = "mutation($text:String!,$waitMillis:Int!){getOrCreateSpeech(text:$text,waitMillis:$waitMillis){status}}";
        for (var variables : List.of(Map.of("text", f.spec.text(), "waitMillis", "0"),
                Map.of("text", f.spec.text()), Map.of("text", 42, "waitMillis", 0))) {
            var response = sendGraphQl(json.writeValueAsString(Map.of("query", mutation, "variables", variables)));
            assertThat(json.readTree(response.body()).path("errors").isEmpty()).isFalse();
        }
        assertNoWork();
    }

    @Test void malformedHttpRequestsCannotPublishSpeechWork() throws Exception {
        for (String body : List.of("{", "[]", "{}", "{\"query\":42}",
                "{\"query\":\"{serviceName}\",\"variables\":[]}",
                "{\"query\":\"{serviceName}\",\"operationName\":42}")) {
            assertThat(sendGraphQl(body).statusCode()).as("Malformed request: %s", body).isEqualTo(400);
        }
        assertNoWork();
    }

    @Test void boundedWaitReturnsPendingWithoutCallingTheProvider() throws Exception {
        var result = lookup(f.spec.text(), 100).path("data").path("getOrCreateSpeech");
        assertThat(result.path("status").asString()).isEqualTo("PENDING");
        assertThat(result.path("audioUrl").asString()).isEmpty();
        assertThat(f.publications).containsExactly(f.spec);
        assertThat(f.providerCalls).hasValue(0);
    }

    @Test void failedJobIsReturnedWithoutQueueingAnotherGeneration() throws Exception {
        f.jobs.ensure(f.spec);
        for (int attempt = 0; attempt < 3; attempt++) {
            f.jobs.failed(f.spec.contentHash(), f.jobs.claim(f.spec.contentHash()));
        }
        var result = lookup(f.spec.text(), 0).path("data").path("getOrCreateSpeech");
        assertThat(result.path("status").asString()).isEqualTo("FAILED");
        assertThat(result.path("audioUrl").asString()).isEmpty();
        assertThat(f.publications).isEmpty();
        assertThat(f.providerCalls).hasValue(0);
    }

    @Test void dependencyFailureReturnsASafeErrorWithTheGraphQlFieldPath() throws Exception {
        server.stop().join();
        startServer(new SpeechLookup(f.jobs, f.audio, spec -> {
            throw new IllegalStateException("private broker credentials");
        }));
        var response = lookup(f.spec.text(), 0);
        var error = response.path("errors").get(0);
        assertThat(error.path("extensions").path("code").asString()).isEqualTo("UNAVAILABLE");
        assertThat(error.path("path").get(0).asString()).isEqualTo("getOrCreateSpeech");
        assertThat(response.toString()).doesNotContain("private broker credentials");
        assertThat(f.providerCalls).hasValue(0);
    }

    private HttpResponse<String> sendGraphQl(String body) throws Exception {
        return http.send(request(f.spec.text(), 0)
                        .header("Authorization", "Bearer " + accessToken)
                        .header("Accept", "application/graphql-response+json, application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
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
