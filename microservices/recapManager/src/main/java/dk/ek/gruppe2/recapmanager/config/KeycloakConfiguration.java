package dk.ek.gruppe2.recapmanager.config;

import java.util.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.util.Assert;

/** Resource server only: AccountManager/Keycloak continue to own login and registration. */
@Configuration
@EnableConfigurationProperties(KeycloakProperties.class)
public class KeycloakConfiguration {
    @Bean public JwtDecoder jwtDecoder(KeycloakProperties properties) {
        Assert.hasText(properties.getIssuer(), "KEYCLOAK_ISSUER_URI must be configured");
        var decoder = NimbusJwtDecoder.withJwkSetUri(properties.resolvedJwkSetUri()).build();
        decoder.setJwtValidator(tokenValidator(properties));
        return decoder;
    }
    public OAuth2TokenValidator<Jwt> tokenValidator(KeycloakProperties properties) {
        OAuth2TokenValidator<Jwt> standard = JwtValidators.createDefaultWithIssuer(properties.getIssuer());
        if (properties.getAudience().isBlank()) return standard;
        return new DelegatingOAuth2TokenValidator<>(standard, jwt -> jwt.getAudience() != null && jwt.getAudience().contains(properties.getAudience())
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Wrong token audience", null)));
    }
    @Bean public JwtAuthenticationConverter jwtAuthenticationConverter(KeycloakProperties properties) {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Set<String> roles = new LinkedHashSet<>();
            if (!"client".equals(properties.getRoleSource())) collect(roles, jwt.getClaims().get("realm_access"));
            if (!"realm".equals(properties.getRoleSource()) && jwt.getClaims().get("resource_access") instanceof Map<?,?> clients)
                collect(roles, clients.get(properties.getRoleClientId()));
            return roles.stream().map(role -> (org.springframework.security.core.GrantedAuthority)new SimpleGrantedAuthority("ROLE_" + role)).toList();
        });
        return converter;
    }
    private static void collect(Set<String> result, Object claim) {
        if (claim instanceof Map<?,?> map && map.get("roles") instanceof Collection<?> roles)
            for (Object role : roles) if (role instanceof String name) result.add(name);
    }
}
