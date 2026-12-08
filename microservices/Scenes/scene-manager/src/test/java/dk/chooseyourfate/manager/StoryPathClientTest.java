package dk.chooseyourfate.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class StoryPathClientTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<StoryPathRequest> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private StoryPathClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        client = new StoryPathClient(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort() + "/graphql");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void readsLastChoiceAtTheSnapshotBoundary() {
        respondWith(
                """
                {"data":{"storyPath":{"snapshotSequence":"9007199254740994",
                "choices":[{"sequence":"1","destinationSceneId":"first"}]}}}
                """,
                """
                {"data":{"storyPath":{"snapshotSequence":"9007199254740994",
                "choices":[{"sequence":"9007199254740994","destinationSceneId":"latest"}]}}}
                """);

        assertEquals("latest", client.latestChoice("char-1", "Bearer test-token").orElseThrow().sceneId());
        assertEquals(2, requests.size());
        assertEquals("Bearer test-token", requests.getFirst().authorization());
        assertEquals("Bearer test-token", requests.getLast().authorization());
        assertEquals("char-1", requests.getLast().variables().path("character").asString());
        assertEquals("0", requests.getFirst().variables().path("after").asString());
        assertEquals("9007199254740993", requests.getLast().variables().path("after").asString());
        assertEquals("9007199254740994", requests.getLast().variables().path("snapshot").asString());
    }

    @Test
    void propagatesDeniedOwnershipFromGraphQl() {
        respondWith("""
                {"data":null,"errors":[{"extensions":{"code":"FORBIDDEN"}}]}
                """);

        var error = assertThrows(ResponseStatusException.class,
                () -> client.latestChoice("char-1", "Bearer test-token"));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    private void respondWith(String... responses) {
        server.createContext("/graphql", exchange -> {
            try (exchange) {
                var variables = json.readTree(exchange.getRequestBody()).path("variables");
                var response = responses[requests.size()].getBytes(StandardCharsets.UTF_8);
                requests.add(new StoryPathRequest(exchange.getRequestHeaders().getFirst("Authorization"), variables));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
    }

    private record StoryPathRequest(String authorization, JsonNode variables) {}
}
