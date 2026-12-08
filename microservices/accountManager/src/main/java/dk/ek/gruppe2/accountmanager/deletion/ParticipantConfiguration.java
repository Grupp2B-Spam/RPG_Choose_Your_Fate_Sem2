package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The real clients, which a test replaces wholesale by setting
 * {@code app.deletion.clients=stub}.
 *
 * <p>Every call carries the step timeout. The orchestrator treats a timeout and a refusal
 * identically — the step did not happen — so an adapter that could block indefinitely
 * would turn "compensate and tell the user" into "hang until the request times out
 * somewhere else", which is the failure mode the persisted state machine exists to
 * replace.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.deletion.clients", havingValue = "http", matchIfMissing = true)
class ParticipantConfiguration {

    @Bean
    RestClient deletionRestClient(DeletionProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getStepTimeout());
        factory.setReadTimeout(properties.getStepTimeout());
        return RestClient.builder().requestFactory(factory).build();
    }

    @Bean
    ServiceTokenSource serviceTokenSource(RestClient deletionRestClient,
                                          @Value("${app.oidc.backchannel-issuer}") String issuer,
                                          @Value("${app.deletion.client-id:account-manager}") String clientId,
                                          @Value("${app.oidc.client-secret}") String clientSecret) {
        return new ServiceTokenSource(deletionRestClient, issuer, clientId, clientSecret);
    }

    @Bean
    IdentityAdmin identityAdmin(RestClient deletionRestClient, ServiceTokenSource tokens,
                                @Value("${app.oidc.backchannel-issuer}") String issuer) {
        return new KeycloakIdentityAdmin(deletionRestClient, tokens, issuer);
    }

    @Bean
    DeletionParticipant characterManagerParticipant(RestClient deletionRestClient, ServiceTokenSource tokens,
                                                    DeletionProperties properties) {
        return new RestParticipant(Participant.CHARACTER_MANAGER, deletionRestClient, tokens,
                properties.getCharacterManagerUri());
    }

    @Bean
    DeletionParticipant storyPathManagerParticipant(RestClient deletionRestClient, ServiceTokenSource tokens,
                                                    DeletionProperties properties) {
        return new GraphQlParticipant(Participant.STORY_PATH_MANAGER, deletionRestClient, tokens,
                properties.getStoryPathManagerUri());
    }

    @Bean
    DeletionParticipant recapManagerParticipant(RestClient deletionRestClient, ServiceTokenSource tokens,
                                                DeletionProperties properties) {
        return new RestParticipant(Participant.RECAP_MANAGER, deletionRestClient, tokens,
                properties.getRecapManagerUri());
    }
}
