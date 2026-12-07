package dk.ek.gruppe2.ttsmanager.config;

import dk.ek.gruppe2.ttsmanager.controller.SpeechEvents;
import dk.ek.gruppe2.ttsmanager.controller.SpeechGraphQlController;
import dk.ek.gruppe2.ttsmanager.messaging.RabbitWorkPublisher;
import dk.ek.gruppe2.ttsmanager.messaging.WorkPublisher;
import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import dk.ek.gruppe2.ttsmanager.repository.JobStore;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;
import dk.ek.gruppe2.ttsmanager.service.SpeechProcessor;
import dk.ek.gruppe2.ttsmanager.service.SpeechQuery;
import dk.ek.gruppe2.ttsmanager.speech.AudioStore;
import dk.ek.gruppe2.ttsmanager.speech.ElevenLabsSynthesizer;
import dk.ek.gruppe2.ttsmanager.speech.MinioAudioStore;
import dk.ek.gruppe2.ttsmanager.speech.SpeechSynthesizer;

import io.minio.MinioClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class TtsConfiguration {
    @Bean ObjectMapper json() { return JsonMapper.builder().build(); }
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean SpeechPolicy policy(Environment env) {
        String format = required(env, "tts.format");
        if (!format.startsWith("mp3_")) throw new IllegalArgumentException("Only MP3 output is currently supported");
        return new SpeechPolicy(number(env, "tts.max-characters", 1, 100000),
                number(env, "tts.max-wait-millis", 0, 30000), required(env, "tts.voice"), required(env, "tts.model"), format);
    }

    @Bean JobStore jobs(JdbcTemplate jdbc, Clock clock, Environment env) {
        int lease = number(env, "tts.lease-seconds", 150, 600);
        int timeout = number(env, "tts.provider-timeout-seconds", 1, 45);
        if (lease <= timeout + 60) throw new IllegalArgumentException("Lease must exceed bounded provider/storage work");
        return new JobStore(jdbc, clock, number(env, "tts.max-attempts", 1, 10), Duration.ofSeconds(lease));
    }

    @Bean AudioStore audio(Environment env) {
        String region = required(env, "tts.minio-region");
        String access = required(env, "tts.minio-access-key");
        String secret = required(env, "tts.minio-secret-key");
        var http = new OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS).build();
        var storage = MinioClient.builder().endpoint(httpUri(env, "tts.minio-endpoint").toString())
                .credentials(access, secret).region(region).httpClient(http).build();
        var signer = MinioClient.builder().endpoint(httpUri(env, "tts.minio-public-endpoint").toString())
                .credentials(access, secret).region(region).httpClient(http).build();
        var audio = new MinioAudioStore(storage, signer, required(env, "tts.minio-bucket"), region,
                number(env, "tts.url-lifetime-seconds", 30, 3600));
        if (env.acceptsProfiles(Profiles.of("local"))) audio.initializeBucket();
        return audio;
    }

    @Bean SpeechSynthesizer synthesizer(Environment env, ObjectMapper json) {
        int limit = number(env, "tts.max-audio-bytes", 1, 52428800);
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
        return new ElevenLabsSynthesizer(http, httpUri(env, "tts.provider-url"), required(env, "tts.provider-key"),
                Duration.ofSeconds(number(env, "tts.provider-timeout-seconds", 1, 45)), limit, json);
    }

    @Bean @Profile("local") Declarables speechQueues(Environment env) {
        String queueName = required(env, "tts.queue");
        var queue = QueueBuilder.durable(queueName).deadLetterExchange("").deadLetterRoutingKey(queueName + ".dlq").build();
        var dlq = QueueBuilder.durable(queueName + ".dlq").build();
        // The publisher owns the exchange contract. Declare its matching topology locally so
        // Docker/manual queue tests do not require a running RecapManager application.
        var exchange = new TopicExchange(required(env, "tts.exchange"), true, false);
        var binding = new Binding(queueName, Binding.DestinationType.QUEUE, required(env, "tts.exchange"),
                required(env, "tts.routing-key"), Map.of());
        return new Declarables(exchange, queue, dlq, binding);
    }

    @Bean WorkPublisher publisher(RabbitTemplate rabbit, ObjectMapper json, Environment env) {
        rabbit.setMandatory(true);
        return new RabbitWorkPublisher(rabbit, json, required(env, "tts.queue"), number(env, "tts.confirm-timeout-millis", 1, 3000));
    }

    @Bean SpeechProcessor processor(JobStore jobs, AudioStore audio, SpeechSynthesizer provider) {
        return new SpeechProcessor(jobs, audio, provider);
    }
    @Bean SpeechQuery queries(JobStore jobs, AudioStore audio) { return new SpeechQuery(jobs, audio); }
    @Bean SpeechLookup lookup(JobStore jobs, SpeechQuery queries, WorkPublisher publisher) {
        return new SpeechLookup(jobs, queries, publisher);
    }
    @Bean SpeechGraphQlController graphql(SpeechLookup lookup, SpeechPolicy policy, InternalSecurity security, ObjectMapper json) { return new SpeechGraphQlController(lookup, policy, security, json); }
    @Bean SpeechEvents events(SpeechProcessor processor, SpeechPolicy policy, InternalSecurity security, ObjectMapper json, JdbcTemplate jdbc,
                             JobStore jobs) {
        return new SpeechEvents(processor, policy, security, json, jdbc, jobs);
    }

    @Bean public InternalSecurity security(Environment env, org.springframework.security.oauth2.jwt.JwtDecoder decoder,
                                           org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter converter) {
        return new InternalSecurity(decoder, converter, env.getProperty("tts.event-secret", ""));
    }

    static String required(Environment env, String key) {
        String value = env.getRequiredProperty(key);
        if (value.isBlank()) throw new IllegalArgumentException(key + " must be configured");
        return value;
    }
    static int number(Environment env, String key, int min, int max) {
        int value = env.getRequiredProperty(key, Integer.class);
        if (value < min || value > max) throw new IllegalArgumentException(key + " outside supported limits");
        return value;
    }
    static URI httpUri(Environment env, String key) {
        URI uri = URI.create(required(env, key));
        if (uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getUserInfo() != null) {
            throw new IllegalArgumentException(key + " must be an HTTP(S) URL without credentials");
        }
        return uri;
    }
}
