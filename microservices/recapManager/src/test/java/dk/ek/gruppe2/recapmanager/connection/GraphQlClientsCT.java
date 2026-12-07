package dk.ek.gruppe2.recapmanager.connection;

import com.sun.net.httpserver.HttpServer;
import dk.ek.gruppe2.recapmanager.config.*;
import dk.ek.gruppe2.recapmanager.graphql.GraphQlException;
import dk.ek.gruppe2.recapmanager.exception.StoryPathException;
import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import dk.ek.gruppe2.recapmanager.speech.*;
import dk.ek.gruppe2.recapmanager.storypath.GraphQlJourneyHistoryClient;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

/** Real HTTP round trips with test-only boundary responses, independent of deployed services. */
class GraphQlClientsCT {
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();
    private HttpServer server;
    private final List<JsonNode> requests = new ArrayList<>();
    private Function<JsonNode, String> response;
    private int status = 200;
    private long delay;
    private String url;
    private String expectedAccount = "42";
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/graphql", exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer verified-test-token-" + expectedAccount);
            assertThat(exchange.getRequestHeaders().containsKey("X-Account-Manager-Id")).isFalse();
            assertThat(exchange.getRequestHeaders().containsKey("X-Gateway-Secret")).isFalse();
            var body = json.readTree(exchange.getRequestBody()); requests.add(body);
            try { Thread.sleep(delay); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            byte[] bytes = response.apply(body).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/graphql-response+json");
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        }); server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/graphql";
        SecurityContextHolder.getContext().setAuthentication(dk.ek.gruppe2.recapmanager.support.KeycloakTestTokens.authentication("42", "USER"));
    }
    @AfterEach void close() { SecurityContextHolder.clearContext(); server.stop(0); http.close(); }
    private GraphQlSpeechClient speech(long grace) {
        var properties = new SpeechProperties(); properties.setUrl(url); properties.setDeadlineGraceMillis(grace);
        return new GraphQlSpeechClient(http, properties, json);
    }
    private GraphQlJourneyHistoryClient history() {
        var properties = new StoryPathProperties(); properties.setUrl(url); properties.setPageSize(1);
        return new GraphQlJourneyHistoryClient(http, properties, json);
    }
    private String page(String owner, long sequence, boolean more, long snapshot) {
        return json.writeValueAsString(Map.of("data", Map.of("getChoicesAfter", Map.of("characterId", 1, "ownerSubject", owner,
                "snapshotSequence", Long.toString(snapshot), "hasMore", more, "choices", sequence == 0 ? List.of() : List.of(Map.of(
                        "sequence", Long.toString(sequence), "choiceId", 7, "fromScene", "Village", "toScene", "Forest",
                        "description", "Travel", "consequence", "Arrived", "storyWeight", 1))))));
    }
    @Test void speechForwardsOnlyTextWaitAndAuthenticatedContext() {
        response = body -> {
            assertThat(body.path("operationName").asString()).isEqualTo("GetOrCreateSpeech");
            assertThat(body.path("variables").size()).isEqualTo(2);
            assertThat(body.path("variables").path("text").asString()).isEqualTo("A journey");
            assertThat(body.path("variables").path("waitMillis").asLong()).isEqualTo(100);
            return json.writeValueAsString(Map.of("data", Map.of("getOrCreateSpeech", Map.of("contentHash", "a".repeat(64),
                    "status", "READY", "audioUrl", "https://audio.test/a.mp3"))));
        };
        assertThat(speech(3000).getOrCreate(new SpeechRequest("A journey", 100)))
                .isEqualTo(new SpeechResponse("a".repeat(64), SpeechStatus.READY, "https://audio.test/a.mp3"));
    }
    @Test void pagesRetainOneSnapshotAndFull64BitCursors() {
        response = body -> { long cursor = Long.parseLong(body.path("variables").path("afterSequence").asString());
            return page("42", cursor + 1, cursor + 1 < 9007199254740994L, 9007199254740994L); };
        var result = history().fetchAfter(1, 9007199254740992L);
        assertThat(result.ownerSubject()).isEqualTo("42");
        assertThat(result.choices()).extracting(c -> c.sequence()).containsExactly(9007199254740993L, 9007199254740994L);
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).path("variables").path("snapshotSequence").asString()).isEqualTo("0");
        assertThat(requests.get(1).path("variables").path("snapshotSequence").asString()).isEqualTo("9007199254740994");
        assertThat(requests.get(1).path("variables").path("afterSequence").asString()).isEqualTo("9007199254740993");
    }
    @Test void unchangedHistoryStillCarriesOwner() {
        response = body -> page("42", 0, false, 2);
        var result = history().fetchAfter(1, 2);
        assertThat(result.ownerSubject()).isEqualTo("42"); assertThat(result.choices()).isEmpty();
    }
    @Test void keycloakSubjectIsPreservedAndLegacyAccountResponseIsRejected() {
        expectedAccount = "8c91237f-a039-40cf-8233-4488542f0ae7";
        SecurityContextHolder.getContext().setAuthentication(dk.ek.gruppe2.recapmanager.support.KeycloakTestTokens.authentication(expectedAccount, "USER"));
        response = body -> {
            assertThat(body.path("query").asString()).contains("ownerSubject").doesNotContain("accountId");
            return page(expectedAccount, 0, false, 0);
        };
        assertThat(history().fetchAfter(1, 0).ownerSubject()).isEqualTo(expectedAccount);
        response = body -> page(expectedAccount, 0, false, 0).replace("ownerSubject", "accountId");
        assertThatThrownBy(() -> history().fetchAfter(1, 0)).isInstanceOf(StoryPathException.class);
    }
    @Test void sharedClientsForwardTheCurrentAccountRatherThanCachingTheFirstCaller() {
        response = body -> page(expectedAccount, 0, false, 0);
        var client = history();
        assertThat(client.fetchAfter(1, 0).ownerSubject()).isEqualTo("42");
        expectedAccount = "43";
        SecurityContextHolder.getContext().setAuthentication(dk.ek.gruppe2.recapmanager.support.KeycloakTestTokens.authentication("43", "USER"));
        assertThat(client.fetchAfter(1, 0).ownerSubject()).isEqualTo("43");
        assertThat(requests).hasSize(2);
    }
    @Test void missingContextPreventsBothNetworkCalls() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> history().fetchAfter(1, 0)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> speech(1000).getOrCreate(new SpeechRequest("A journey", 0))).isInstanceOf(AccessDeniedException.class);
        assertThat(requests).isEmpty();
    }
    @Test void errorsAndIncompleteSnapshotsFailClosed() {
        var client = history();
        for (String invalid : List.of("{\"data\":{\"getChoicesAfter\":null},\"errors\":[{\"message\":\"Failed\"}]}",
                page("", 0, false, 0), page("42", 1, false, 2), page("42", 1, true, 1), page("42", 0, true, 2),
                page("42", 1, false, 1).replace("\"sequence\":\"1\"", "\"sequence\":\"9223372036854775808\""))) {
            response = body -> invalid;
            assertThatThrownBy(() -> client.fetchAfter(1, 0)).isInstanceOf(StoryPathException.class);
        }
    }
    @Test void changedOwnerOrSnapshotBetweenPagesIsRejected() {
        for (boolean changedOwner : List.of(true, false)) {
            requests.clear();
            response = body -> requests.size() == 1 ? page("42", 1, true, 2)
                    : page(changedOwner ? "43" : "42", 2, false, changedOwner ? 2 : 3);
            assertThatThrownBy(() -> history().fetchAfter(1, 0)).isInstanceOf(StoryPathException.class);
        }
    }
    @Test void httpAndGraphQlAuthFailuresPreserveSecurityMeaning() {
        for (int code : List.of(200, 401, 403)) {
            status = code;
            response = body -> "{\"errors\":[{\"extensions\":{\"code\":\"" + (code == 403 ? "FORBIDDEN" : "UNAUTHENTICATED") + "\"}}]}";
            Class<? extends RuntimeException> expected = code == 403 ? AccessDeniedException.class : BadCredentialsException.class;
            assertThatThrownBy(() -> history().fetchAfter(1, 0)).isInstanceOf(expected);
            assertThatThrownBy(() -> speech(1000).getOrCreate(new SpeechRequest("A journey", 0))).isInstanceOf(expected);
        }
    }
    @Test void responseDeadlineIsBounded() {
        delay = 500; response = body -> "{}";
        assertThatThrownBy(() -> speech(100).getOrCreate(new SpeechRequest("A journey", 0))).isInstanceOf(GraphQlException.TimedOut.class);
    }
    @Test void partialOrMalformedSpeechDataCannotBecomeReadyAudio() {
        for (String invalid : List.of(
                "{\"data\":{\"getOrCreateSpeech\":{\"status\":\"READY\"}},\"errors\":[{\"message\":\"Unavailable\"}]}",
                "{\"data\":{\"getOrCreateSpeech\":{\"status\":\"READY\"}}}")) {
            response = body -> invalid;
            assertThatThrownBy(() -> speech(1000).getOrCreate(new SpeechRequest("A journey", 0))).isInstanceOf(GraphQlException.class);
        }
    }
}
