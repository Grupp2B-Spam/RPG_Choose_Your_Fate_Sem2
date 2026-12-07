package dk.ek.gruppe2.ttsmanager.connection.live;

import dk.ek.gruppe2.ttsmanager.connection.support.LiveSpeechApplication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

/** TTS-owned test runner. Exposes network settings, never Java classes, to other projects. */
public final class SpeechTestHost {
    private SpeechTestHost() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Supply the output environment-file path");
        var settings = new LiveSupport();
        var speech = new LiveSpeechApplication(settings::value, Path.of("target"), "");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            speech.close();
            settings.close();
        }));
        Path output = Path.of(args[0]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        // The helper has already verified HTTP readiness and the real RabbitMQ consumer.
        Path pending = output.resolveSibling(output.getFileName() + ".pending");
        Files.writeString(pending, "LIVE_TEST_TTS_GRAPHQL_URL=" + speech.url() + "/graphql"
                + "\nKEYCLOAK_ISSUER_URI=" + speech.issuer()
                + "\nKEYCLOAK_JWK_SET_URI=" + speech.jwks()
                + "\nKEYCLOAK_AUDIENCE=test-api"
                + "\nLIVE_TEST_ACCESS_TOKEN=" + speech.token()
                + "\nLIVE_TEST_TTS_EXCHANGE=" + speech.exchange()
                + "\nLIVE_TEST_TTS_QUEUE=" + speech.queue()
                + "\nLIVE_TEST_EXPECTED_AUDIO=" + new String(LiveSpeechApplication.AUDIO, StandardCharsets.UTF_8)
                + "\n", StandardCharsets.UTF_8);
        Files.move(pending, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        new CountDownLatch(1).await();
    }
}
