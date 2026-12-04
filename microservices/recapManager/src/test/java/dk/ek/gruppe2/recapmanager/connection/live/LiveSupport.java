package dk.ek.gruppe2.recapmanager.connection.live;

import com.rabbitmq.client.ConnectionFactory;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.Properties;
import java.util.function.Supplier;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

/** Test-only settings and bounded real transports; this helper does not start dependencies. */
final class LiveSupport implements AutoCloseable {
    final ObjectMapper json = JsonMapper.builder().build();
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Properties settings = new Properties();

    LiveSupport() throws IOException {
        Path file = Path.of(System.getenv().getOrDefault("LIVE_TEST_CONFIG", ".local/live-connections.properties"));
        if (Files.exists(file)) try (var input = Files.newBufferedReader(file)) { settings.load(input); }
    }

    String value(String name, String fallback) {
        return System.getenv().getOrDefault(name, settings.getProperty(name, fallback));
    }

    String required(String name) {
        String value = value(name, "");
        if (value.isBlank()) throw new IllegalStateException("Live connection tests require " + name
                + " (environment or .local/live-connections.properties); no tests are skipped");
        return value;
    }

    Duration timeout() {
        int seconds = Integer.parseInt(value("LIVE_TEST_TIMEOUT_SECONDS", "120"));
        if (seconds < 5 || seconds > 300) throw new IllegalArgumentException("Live timeout must be 5-300 seconds");
        return Duration.ofSeconds(seconds);
    }

    Connection database() throws SQLException { return database(""); }

    Connection database(String prefix) throws SQLException {
        String uri = required(prefix + "MYSQL_URI");
        if (!uri.startsWith("jdbc:mysql://")) throw new IllegalArgumentException("Live tests require an actual MySQL URI");
        if (!uri.contains("connectTimeout=")) uri += (uri.contains("?") ? "&" : "?") + "connectTimeout=3000";
        if (!uri.contains("socketTimeout=")) uri += "&socketTimeout=5000";
        return DriverManager.getConnection(uri, required(prefix + "MYSQL_USERNAME"), required(prefix + "MYSQL_PASSWORD"));
    }

    com.rabbitmq.client.Connection broker() throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost(required("RABBITMQ_HOST"));
        factory.setPort(Integer.parseInt(value("RABBITMQ_PORT", "5672")));
        factory.setVirtualHost(value("RABBITMQ_VIRTUAL_HOST", "/"));
        factory.setUsername(required("RABBITMQ_USERNAME"));
        factory.setPassword(required("RABBITMQ_PASSWORD"));
        factory.setConnectionTimeout(3000);
        factory.setHandshakeTimeout(3000);
        factory.setChannelRpcTimeout(3000);
        factory.setAutomaticRecoveryEnabled(false);
        return factory.newConnection("live-connections-" + java.util.UUID.randomUUID());
    }

    <T> T await(String description, Supplier<T> probe) throws InterruptedException {
        long end = System.nanoTime() + timeout().toNanos();
        do {
            T result = probe.get();
            if (result != null) return result;
            Thread.sleep(1000);
        } while (System.nanoTime() < end);
        throw new AssertionError(description + " did not complete within " + timeout().toSeconds() + " seconds");
    }

    void downloadAudio(String address) throws Exception {
        assertThat(address != null && !address.isBlank()).as("TTS returned an audio object URL").isTrue();
        URI uri = URI.create(address);
        assertThat(java.util.Set.of("http", "https").contains(uri.getScheme())).isTrue();
        // Do not leak a presigned URL's query credentials in a transport exception.
        try {
            var response = http.send(HttpRequest.newBuilder(uri).timeout(timeout()).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body()) {
                assertThat(response.statusCode()).as("MinIO signed audio GET status").isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("audio/");
                byte[] audio = input.readNBytes(20971521);
                assertThat(audio).as("MinIO returned the mocked provider bytes")
                        .containsExactly(required("LIVE_TEST_EXPECTED_AUDIO").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (IOException transportFailure) {
            throw new AssertionError("Audio download failed; presigned URL omitted");
        }
    }

    @Override public void close() { http.close(); }
}
