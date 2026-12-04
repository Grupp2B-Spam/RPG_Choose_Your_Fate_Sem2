package dk.ek.gruppe2.recapmanager.config;

import dk.ek.gruppe2.recapmanager.storypath.*;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.beans.factory.annotation.Qualifier;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(StoryPathProperties.class)
public class StoryPathClientConfig {
    @Bean(destroyMethod = "close")
    public HttpClient storyPathHttpClient(StoryPathProperties properties) {
        // Never redirect internal credentials to a different endpoint.
        return HttpClient.newBuilder().connectTimeout(Duration.ofMillis(properties.getDeadlineMillis()))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    public JourneyHistoryClient graphQlJourneyHistoryClient(@Qualifier("storyPathHttpClient") HttpClient http,
                                                            StoryPathProperties properties, ObjectMapper json) {
        return new GraphQlJourneyHistoryClient(http, properties, json);
    }

}
