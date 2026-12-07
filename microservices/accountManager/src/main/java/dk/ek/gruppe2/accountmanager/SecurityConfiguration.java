package dk.ek.gruppe2.accountmanager;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {
    private static final String OIDC_ENDPOINTS = "/protocol/openid-connect";
    private static final String CLIENT_ID = "account-manager";

    /** Both authenticate the request itself; neither can rely on a session existing. */
    private static final String[] SESSIONLESS_DELETION_ENDPOINTS = {
            "/api/accounts/deletion/cancel",
            "/api/accounts/deletion/*/receipt"
    };

    @Bean
    ClientRegistrationRepository keycloakClient(
            @Value("${app.oidc.web-origin}") String webOrigin,
            @Value("${app.oidc.issuer}") String issuer,
            @Value("${app.oidc.backchannel-issuer}") String backchannelIssuer,
            @Value("${app.oidc.client-secret}") String clientSecret) {
        Assert.hasText(clientSecret, "Set ACCOUNT_OIDC_CLIENT_SECRET to the Keycloak client secret");
        var registration = ClientRegistration.withRegistrationId("keycloak")
                .clientId(CLIENT_ID)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .redirectUri(webOrigin + "/login/oauth2/code/keycloak")
                .issuerUri(issuer)
                .authorizationUri(issuer + OIDC_ENDPOINTS + "/auth")
                .tokenUri(backchannelIssuer + OIDC_ENDPOINTS + "/token")
                .jwkSetUri(backchannelIssuer + OIDC_ENDPOINTS + "/certs")
                .scope("openid", "profile", "email")
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    @Bean
    OAuth2AuthorizedClientRepository accountSessions() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    SecurityFilterChain accountSecurity(HttpSecurity http,
                                        @Value("${app.oidc.web-origin}") String webOrigin,
                                        @Value("${app.oidc.issuer}") String issuer) throws Exception {
        String endSessionUrl = UriComponentsBuilder.fromUriString(issuer + OIDC_ENDPOINTS + "/logout")
                .queryParam("client_id", CLIENT_ID)
                .queryParam("post_logout_redirect_uri", webOrigin + "/")
                .build().encode().toUriString();

        return http
                // The two deletion endpoints below carry their own credential in the
                // request — a one-time token and the gateway secret — rather than a
                // session cookie, so there is no cookie for a cross-site form to ride on
                // and nothing for a CSRF token to protect.
                .csrf(csrf -> csrf.ignoringRequestMatchers(SESSIONLESS_DELETION_ENDPOINTS))
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(exceptions ->
                        exceptions.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(requests -> requests
                        // Deliberately reachable without a session. Phase 1 of the deletion
                        // saga disables the Keycloak user, so the one person entitled to
                        // cancel can no longer sign in to do it; and the receipt is worth
                        // reading precisely when the account it describes is gone.
                        .requestMatchers(SESSIONLESS_DELETION_ENDPOINTS).permitAll()
                        .anyRequest().authenticated())
                .oauth2Login(login -> login
                        .defaultSuccessUrl(webOrigin + "/account", true)
                        .failureUrl(webOrigin + "/?login=failed"))
                .logout(logout -> logout
                        .logoutUrl("/auth/keycloak/logout")
                        .deleteCookies("ACCOUNT_SESSION")
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.sendRedirect(endSessionUrl)))
                .build();
    }
}
