package dk.ek.gruppe2.recapmanager.connection.live;

import dk.ek.gruppe2.recapmanager.ChooseYourFateBackendApplication;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Real application lifecycle; Ollama and the separate TTS process's provider are test-only HTTP stubs. */
final class RecapLiveApplication implements AutoCloseable {
    private final ConfigurableApplicationContext context;

    RecapLiveApplication(LiveSupport live, String ollamaAddress, ExternalSpeechService speech) {
        if (!ollamaAddress.startsWith("http://127.0.0.1:")) throw new IllegalArgumentException("Test Ollama must be local");
        Map<String, Object> settings = new HashMap<>();
        settings.put("server.port", 0);
        settings.put("server.address", "127.0.0.1");
        settings.put("spring.devtools.restart.enabled", false);
        settings.put("spring.devtools.livereload.enabled", false);
        settings.put("spring.main.banner-mode", "off");
        settings.put("spring.jpa.show-sql", false);
        settings.put("logging.level.org.hibernate.SQL", "WARN");
        settings.put("spring.ai.ollama.base-url", ollamaAddress);
        settings.put("spring.ai.ollama.chat.options.model", "test-only-model");
        settings.put("spring.ai.ollama.init.pull-model-strategy", "never");
        settings.put("app.ai.enabled", true);
        settings.put("app.recap-events.exchange", speech.exchange());
        settings.put("app.recap-events.routing-key", "recap.generated.v2");
        settings.put("spring.rabbitmq.port", live.value("RABBITMQ_PORT", "5672"));
        settings.put("spring.rabbitmq.virtual-host", live.value("RABBITMQ_VIRTUAL_HOST", "/"));
        settings.put("app.storypath.plaintext", live.value("STORYPATH_GRPC_PLAINTEXT", "false"));
        settings.put("app.speech.plaintext", speech.plaintext());
        settings.put("app.speech.target", speech.target());
        // StoryPath remains an uncalled connection contract in the speech-only CI scenario.
        settings.put("app.storypath.target", live.value("STORYPATH_GRPC_TARGET", "localhost:9091"));
        Map.ofEntries(
                Map.entry("spring.datasource.url", "MYSQL_URI"),
                Map.entry("spring.datasource.username", "MYSQL_USERNAME"),
                Map.entry("spring.datasource.password", "MYSQL_PASSWORD"),
                Map.entry("spring.rabbitmq.host", "RABBITMQ_HOST"),
                Map.entry("spring.rabbitmq.username", "RABBITMQ_USERNAME"),
                Map.entry("spring.rabbitmq.password", "RABBITMQ_PASSWORD"),
                Map.entry("app.security.internal-secret", "INTERNAL_GATEWAY_SECRET"))
                .forEach((property, name) -> settings.put(property, live.required(name)));
        var application = new SpringApplication(ChooseYourFateBackendApplication.class);
        // Highest priority: neither application files nor inherited environment can select a real model.
        application.addInitializers(app -> {
            app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("live connection test wiring", settings));
            // This boot runs on the test classpath. Exclude other suites' nested test configurations,
            // which must not replace real clients/storage/security in a live application.
            app.getBeanFactory().registerSingleton("liveTestPackageExclusion", new org.springframework.boot.context.TypeExcludeFilter() {
                @Override public boolean match(org.springframework.core.type.classreading.MetadataReader reader,
                                                org.springframework.core.type.classreading.MetadataReaderFactory factory) {
                    String name = reader.getClassMetadata().getClassName();
                    return name.startsWith("dk.ek.gruppe2.recapmanager.integration.")
                            || name.startsWith("dk.ek.gruppe2.recapmanager.unit.")
                            || name.startsWith("dk.ek.gruppe2.recapmanager.connection.");
                }
            });
        });
        context = application.run();
    }

    String endpoint() {
        return "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port")
                + "/choose-your-fate/ai/ask";
    }

    dk.ek.gruppe2.recapmanager.speech.SpeechClient speechClient() {
        return context.getBean(dk.ek.gruppe2.recapmanager.speech.SpeechClient.class);
    }


    @Override public void close() { context.close(); }
}
