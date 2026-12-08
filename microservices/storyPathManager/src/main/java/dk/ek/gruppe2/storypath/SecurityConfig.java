package dk.ek.gruppe2.storypath;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

/** Resource server only: AccountManager owns browser sessions; both queries verify its forwarded Keycloak token. */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfig {
    @Bean
    SecurityFilterChain storyPathSecurity(HttpSecurity http, JwtAuthenticationConverter converter) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // GraphQL is one endpoint, so the deletion mutations cannot be told apart
                // from the queries by path. ACCOUNT_DELETION gets in here and @PreAuthorize
                // on each operation decides which half of the schema the caller may use.
                .authorizeHttpRequests(requests -> requests.anyRequest().hasAnyRole("USER", "ADMIN", "ACCOUNT_DELETION"))
                .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${storypath.security.issuer}") String issuer,
                          @Value("${storypath.security.audience}") String audience,
                          @Value("${storypath.security.jwk-set-uri}") String jwkSetUri) {
        Assert.hasText(issuer, "KEYCLOAK_ISSUER_URI must be configured");
        Assert.hasText(audience, "KEYCLOAK_AUDIENCE must be configured");
        String keys = jwkSetUri.isBlank()
                ? issuer.replaceAll("/+$", "") + "/protocol/openid-connect/certs" : jwkSetUri;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(3));
        var decoder = NimbusJwtDecoder.withJwkSetUri(keys).jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(factory)).build();
        // Signature, issuer, expiry/not-before and audience are checked independently by this service.
        OAuth2TokenValidator<Jwt> requiredClaims = jwt ->
                jwt.getExpiresAt() != null && StringUtils.hasText(jwt.getSubject())
                        && jwt.getAudience() != null && jwt.getAudience().contains(audience)
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer), requiredClaims));
        return decoder;
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter(
            @Value("${storypath.security.role-source:realm}") String source,
            @Value("${storypath.security.role-client-id:}") String clientId) {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Set<String> roles = new LinkedHashSet<>();
            if (!"client".equals(source)) collectRoles(roles, jwt.getClaims().get("realm_access"));
            if (!"realm".equals(source) && jwt.getClaims().get("resource_access") instanceof Map<?, ?> clients) {
                collectRoles(roles, clients.get(clientId));
            }
            return roles.stream().map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role)).toList();
        });
        return converter;
    }

    private static void collectRoles(Set<String> result, Object claim) {
        if (claim instanceof Map<?, ?> map && map.get("roles") instanceof Collection<?> roles) {
            for (Object role : roles) if (role instanceof String name) result.add(name);
        }
    }
}
