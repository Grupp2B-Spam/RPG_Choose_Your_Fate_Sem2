package dk.ek.gruppe2.recapmanager.connection.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/** Test-only Ollama HTTP boundary. No forwarding, real model, downloads or provider credentials. */
public final class OllamaTestServer implements AutoCloseable {
    private final HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final String narrative = "Test journey summary " + UUID.randomUUID();

    public OllamaTestServer() throws IOException {
        var json = JsonMapper.builder().build();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            try {
                var input = json.readTree(exchange.getRequestBody());
                if (!"POST".equals(exchange.getRequestMethod()) || input.path("stream").asBoolean()) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                int characterId = 0;
                boolean historyRead = false;
                boolean updateStaged = false;
                for (var message : input.path("messages")) {
                    if ("user".equals(message.path("role").asString())) {
                        var match = Pattern.compile("character with ID: (\\d+)").matcher(message.path("content").asString());
                        if (match.find()) characterId = Integer.parseInt(match.group(1));
                    }
                    if ("assistant".equals(message.path("role").asString())) {
                        for (var tool : message.path("tool_calls")) {
                            String name = tool.path("function").path("name").asString();
                            historyRead |= "getCharacterPathHistory".equals(name);
                            updateStaged |= "updateCharacterPathSummary".equals(name);
                        }
                    }
                }
                if (characterId <= 0) throw new IllegalArgumentException("Expected the actual AiService user prompt");
                Map<String, Object> message = new LinkedHashMap<>();
                message.put("role", "assistant");
                message.put("content", updateStaged ? narrative : "");
                if (!updateStaged) {
                    String name = historyRead ? "updateCharacterPathSummary" : "getCharacterPathHistory";
                    Map<String, Object> arguments = new LinkedHashMap<>();
                    arguments.put("characterId", characterId);
                    if (historyRead) arguments.put("summary", narrative);
                    message.put("tool_calls", List.of(Map.of("function", Map.of("name", name, "arguments", arguments))));
                }
                calls.incrementAndGet();
                byte[] body = json.writeValueAsBytes(Map.of("model", input.path("model").asString(),
                        "created_at", Instant.now().toString(), "message", message, "done", true, "done_reason", "stop"));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (Exception failure) {
                byte[] body = "Test Ollama request did not match the supported tool flow".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(500, body.length);
                exchange.getResponseBody().write(body);
            } finally { exchange.close(); }
        });
        server.start();
    }

    public String address() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    public int calls() { return calls.get(); }
    public String narrative() { return narrative; }
    @Override public void close() { server.stop(0); }
}
