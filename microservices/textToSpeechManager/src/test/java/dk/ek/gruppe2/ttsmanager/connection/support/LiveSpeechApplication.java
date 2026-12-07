package dk.ek.gruppe2.ttsmanager.connection.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/** Test-only real TTS process with an isolated queue and a forced, non-forwarding provider stub. */
public final class LiveSpeechApplication implements AutoCloseable {
    public static final byte[] AUDIO = "ID3-test-only-ElevenLabs-response".getBytes(StandardCharsets.US_ASCII);
    private final dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens keys;
    private final HttpServer provider;
    private final AtomicInteger calls = new AtomicInteger();
    private final String suffix = UUID.randomUUID().toString();
    private final int port;
    private Process process;
    private final Map<String, String> brokerSettings;

    public LiveSpeechApplication(BiFunction<String, String, String> settings, Path target, String databasePrefix) throws Exception {
        // Validate every external setting before starting a process or publishing work.
        Map<String, String> environment = new HashMap<>();
        for (String name : List.of("MYSQL_URI", "MYSQL_USERNAME", "MYSQL_PASSWORD")) {
            environment.put(name, required(settings, databasePrefix + name));
        }
        for (String name : List.of("MINIO_ENDPOINT", "MINIO_PUBLIC_ENDPOINT", "MINIO_ACCESS_KEY", "MINIO_SECRET_KEY",
                "RABBITMQ_HOST", "RABBITMQ_USERNAME", "RABBITMQ_PASSWORD", "TTS_EVENT_SECRET")) environment.put(name, required(settings, name));
        for (var entry : Map.of("RABBITMQ_PORT", "5672", "MINIO_BUCKET", "tts-audio", "MINIO_REGION", "us-east-1").entrySet()) {
            environment.put(entry.getKey(), settings.apply(entry.getKey(), entry.getValue()));
        }
        environment.put("RABBITMQ_VIRTUAL_HOST", settings.apply("RABBITMQ_VIRTUAL_HOST", "/"));
        brokerSettings = Map.copyOf(environment);
        Path jar;
        try (var files = Files.list(target)) {
            var jars = files.filter(path -> path.getFileName().toString().matches("text-to-speech-manager-.+\\.jar")).toList();
            if (jars.size() != 1) throw new IllegalStateException("Build TTS first: expected exactly one packaged TTS jar in " + target);
            jar = jars.getFirst().toAbsolutePath();
        }
        try (var socket = new java.net.ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v1/text-to-speech/", exchange -> {
            try {
                if (!"POST".equals(exchange.getRequestMethod())
                        || !"test-only-no-provider-credentials".equals(exchange.getRequestHeaders().getFirst("xi-api-key"))) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                exchange.getRequestBody().readAllBytes();
                calls.incrementAndGet();
                exchange.getResponseHeaders().set("Content-Type", "audio/mpeg");
                exchange.sendResponseHeaders(200, AUDIO.length);
                exchange.getResponseBody().write(AUDIO);
            } finally { exchange.close(); }
        });
        keys = new dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens();
        environment.put("KEYCLOAK_ISSUER_URI", issuer());
        environment.put("KEYCLOAK_JWK_SET_URI", jwks());
        environment.put("KEYCLOAK_LOCAL_JWK_SET_URI", jwks());
        environment.put("KEYCLOAK_AUDIENCE", "test-api");
        provider.start();
        try {
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            var command = new ProcessBuilder(java, "-jar", jar.toString(), "--spring.profiles.active=local",
                    "--tts.port=" + port,
                    "--tts.provider-url=http://127.0.0.1:" + provider.getAddress().getPort(),
                    "--tts.provider-key=test-only-no-provider-credentials",
                    "--tts.exchange=" + exchange(), "--tts.queue=" + queue(), "--tts.routing-key=recap.generated.v2",
                    "--spring.rabbitmq.virtual-host=" + settings.apply("RABBITMQ_VIRTUAL_HOST", "/"));
            command.environment().putAll(environment);
            // Do not pass an inherited paid-provider credential, even though CLI settings already override it.
            command.environment().remove("ELEVEN_LABS_API_KEY");
            command.environment().remove("TTS_PROVIDER_URL");
            // Do not persist subprocess output: startup failures can include infrastructure credentials/URLs.
            command.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            process = command.start();
            try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()) {
                long end = System.nanoTime() + Duration.ofSeconds(60).toNanos();
                boolean ready = false;
                while (process.isAlive() && System.nanoTime() < end) {
                    try {
                        ready = http.send(HttpRequest.newBuilder(URI.create(url() + "/health/ready"))
                                .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode() == 200
                                && consumerReady();
                        if (ready) break;
                    } catch (IOException notReady) { /* bounded startup polling */ }
                    Thread.sleep(250);
                }
                if (!ready) throw new IllegalStateException("Test-owned TTS did not start; check real database, broker, MinIO and trust settings");
            }
        } catch (Exception failure) { close(); throw failure; }
    }

    private static String required(BiFunction<String, String, String> settings, String name) {
        String value = settings.apply(name, "");
        if (value.isBlank()) throw new IllegalStateException("Live test-owned TTS requires " + name);
        return value;
    }

    public String token() { return keys.token("42", "USER"); }
    public String issuer() { return keys.issuer(); }
    public String jwks() { return keys.jwks(); }
    public String target() { return "127.0.0.1:" + port; }
    public String url() { return "http://" + target(); }
    public String exchange() { return "live-test.recap." + suffix; }
    public String queue() { return "live-test.tts." + suffix; }
    public int providerCalls() { return calls.get(); }

    private boolean consumerReady() {
        try (var broker = brokerFactory().newConnection(); var channel = broker.createChannel()) {
            return channel.queueDeclarePassive(queue()).getConsumerCount() > 0;
        } catch (Exception notReady) { return false; }
    }

    private com.rabbitmq.client.ConnectionFactory brokerFactory() {
        var factory = new com.rabbitmq.client.ConnectionFactory();
        factory.setHost(brokerSettings.get("RABBITMQ_HOST"));
        factory.setPort(Integer.parseInt(brokerSettings.get("RABBITMQ_PORT")));
        factory.setUsername(brokerSettings.get("RABBITMQ_USERNAME"));
        factory.setPassword(brokerSettings.get("RABBITMQ_PASSWORD"));
        factory.setVirtualHost(brokerSettings.getOrDefault("RABBITMQ_VIRTUAL_HOST", "/"));
        factory.setConnectionTimeout(3000);
        factory.setHandshakeTimeout(3000);
        factory.setChannelRpcTimeout(3000);
        factory.setAutomaticRecoveryEnabled(false);
        return factory;
    }

    @Override public void close() {
        if (process != null) {
            process.destroy();
            try {
                if (!process.waitFor(10, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS); }
            } catch (InterruptedException interrupted) { process.destroyForcibly(); Thread.currentThread().interrupt(); }
        }
        provider.stop(0); keys.close();
        // Delete only resources named with this fixture's random UUID, never application queues.
        try (var broker = brokerFactory().newConnection(); var channel = broker.createChannel()) {
            channel.queueDelete(queue());
            channel.queueDelete(queue() + ".dlq");
            channel.exchangeDelete(exchange());
        } catch (Exception cleanupFailure) {
            // Startup may have failed before topology creation. Resources are uniquely named for manual cleanup.
        }
    }
}
