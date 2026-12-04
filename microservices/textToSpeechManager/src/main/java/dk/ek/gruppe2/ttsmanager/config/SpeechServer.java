package dk.ek.gruppe2.ttsmanager.config;

import dk.ek.gruppe2.ttsmanager.controller.SpeechEvents;
import dk.ek.gruppe2.ttsmanager.controller.SpeechGraphQlController;

import com.linecorp.armeria.server.Server;
import java.time.Duration;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** One Knative application port for GraphQL, event delivery and health checks. */
@Component
public final class SpeechServer implements SmartLifecycle {
    private final Server server;
    private volatile boolean running;

    public SpeechServer(SpeechGraphQlController graphql, SpeechEvents events, Environment env) {
        server = build(TtsConfiguration.number(env, "tts.port", 1, 65535), graphql, events);
    }

    public static Server build(int port, SpeechGraphQlController graphql, SpeechEvents events) {
        return Server.builder().http(port).maxRequestLength(262144).requestTimeout(Duration.ofSeconds(120))
                .gracefulShutdownTimeout(Duration.ofSeconds(1), Duration.ofSeconds(125))
                .annotatedService(graphql)
                .annotatedService(events).build();
    }

    @Override public void start() { server.start().join(); running = true; }
    @Override public void stop() { server.stop().join(); running = false; }
    @Override public void stop(Runnable callback) { stop(); callback.run(); }
    @Override public boolean isRunning() { return running; }
    @Override public int getPhase() { return Integer.MAX_VALUE; }
}
