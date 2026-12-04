package dk.ek.gruppe2.recapmanager.config;

import dk.ek.gruppe2.recapmanager.speech.*;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(SpeechProperties.class)
public class SpeechClientConfig {
    @Bean(destroyMethod = "close")
    public HttpClient speechHttpClient(SpeechProperties properties) {
        return HttpClient.newBuilder().connectTimeout(Duration.ofMillis(properties.getDeadlineGraceMillis()))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }
    @Bean
    public SpeechClient graphQlSpeechClient(@Qualifier("speechHttpClient") HttpClient http,
                                           SpeechProperties properties, ObjectMapper json) {
        return new GraphQlSpeechClient(http, properties, json);
    }
}
