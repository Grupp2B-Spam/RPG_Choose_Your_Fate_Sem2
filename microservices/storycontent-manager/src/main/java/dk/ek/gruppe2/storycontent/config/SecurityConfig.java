package dk.ek.gruppe2.storycontent.config;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;

import jakarta.servlet.DispatcherType;

/**
 * This service is an OAuth2 resource server. It issues nothing and sees no passwords: a
 * caller gets a token from Keycloak and sends it here, and this validates the signature
 * against Keycloak's public key.
 *
 * <p>The key is fetched from Keycloak's JWKS endpoint the first time it is needed and
 * cached afterwards, so there is no call to Keycloak per request.
 *
 * <p><b>Authentication is shared across the system; authorization is ours.</b> Every
 * service validates the same token in the same way. What makes this one different is only
 * what it demands of it: the authoring API requires the admin role, because the people
 * who use it write the game's content.
 *
 * <p>The grant a caller used is deliberately invisible here. A password grant from a
 * script and an authorization code flow from a browser produce the same token, so the
 * client can be replaced without touching this class.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    /** Authority names carry Spring's {@code ROLE_} prefix; Keycloak's role names do not. */
    private static final String ROLE_PREFIX = "ROLE_";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            SecurityProperties properties,
            JwtAuthenticationConverter jwtAuthenticationConverter) throws Exception {

        return http
                // A bearer token is sent deliberately on every request, so there are no
                // cookies to forge and nothing for CSRF to protect.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(authorize -> {
                    authorize.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();

                    // Kubernetes sends no token. Requiring one here makes readiness a
                    // permanent 401, so the pod never joins the Service and the
                    // deployment hangs with no useful error anywhere.
                    authorize.requestMatchers("/actuator/health", "/actuator/health/**").permitAll();

                    if (properties.isPublicDocs()) {
                        authorize.requestMatchers(
                                "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs/**").permitAll();
                    }

                    // The whole API is authoring. There is no player-facing route here,
                    // so there is no reason for a plain USER to reach any of it.
                    authorize.requestMatchers("/admin/**")
                            .hasRole(properties.getAdminRole());

                    authorize.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)))
                .build();
    }

    /**
     * Validates the signature against Keycloak's published keys.
     *
     * <p>The keys are read only from the configured endpoint — never from a {@code jku}
     * or {@code iss} URL inside the token itself, which would let a forged token nominate
     * the key used to check it.
     */
    @Bean
    public JwtDecoder jwtDecoder(SecurityProperties properties, OAuth2TokenValidator<Jwt> tokenValidator) {
        Assert.hasText(properties.getIssuer(),
                "app.security.issuer (KEYCLOAK_ISSUER_URI) must be set to the realm's issuer");

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(properties.resolvedJwkSetUri())
                .build();
        decoder.setJwtValidator(tokenValidator);
        return decoder;
    }

    /**
     * Issuer, expiry and not-before come from Spring's defaults, which also allow a
     * little clock skew. Audience is added here, and only when it is configured — see
     * {@link SecurityProperties#getAudience()}.
     */
    @Bean
    public OAuth2TokenValidator<Jwt> tokenValidator(SecurityProperties properties) {
        OAuth2TokenValidator<Jwt> standard = JwtValidators.createDefaultWithIssuer(properties.getIssuer());

        if (properties.getAudience().isBlank()) {
            return standard;
        }

        OAuth2TokenValidator<Jwt> audience = jwt ->
                jwt.getAudience() != null && jwt.getAudience().contains(properties.getAudience())
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                                "Token is not addressed to " + properties.getAudience(), null));

        return new DelegatingOAuth2TokenValidator<>(standard, audience);
    }

    /**
     * Turns Keycloak's role claims into Spring authorities.
     *
     * <p>Keycloak puts realm roles in {@code realm_access.roles} and per-client roles in
     * {@code resource_access.<client>.roles}. Which to read is configuration, because it
     * is a realm decision rather than a property of this service.
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter(SecurityProperties properties) {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Set<String> roles = new LinkedHashSet<>();

            if (!"client".equals(properties.getRoleSource())) {
                collectRoles(roles, jwt.getClaims().get("realm_access"));
            }
            if (!"realm".equals(properties.getRoleSource())
                    && jwt.getClaims().get("resource_access") instanceof Map<?, ?> clients) {
                collectRoles(roles, clients.get(properties.getRoleClientId()));
            }

            List<GrantedAuthority> authorities = new java.util.ArrayList<>();
            for (String role : roles) {
                authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + role));
            }
            return authorities;
        });
        return converter;
    }

    private void collectRoles(Set<String> target, Object accessClaim) {
        if (accessClaim instanceof Map<?, ?> access && access.get("roles") instanceof Collection<?> roles) {
            for (Object role : roles) {
                if (role instanceof String name) {
                    target.add(name);
                }
            }
        }
    }
}
