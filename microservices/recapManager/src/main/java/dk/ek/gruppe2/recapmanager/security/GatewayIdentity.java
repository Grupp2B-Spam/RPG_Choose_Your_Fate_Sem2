package dk.ek.gruppe2.recapmanager.security;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Forward the verified access token unchanged; identity headers are never trusted. */
public final class GatewayIdentity {
    private GatewayIdentity() {}
    public static boolean validOwnerSubject(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && value.chars().allMatch(c -> c >= 33 && c <= 126);
    }
    public static String subject(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()
                || !validOwnerSubject(token.getToken().getSubject()))
            throw new AccessDeniedException("A verified Keycloak subject is required");
        return token.getToken().getSubject();
    }
    public static Map<String,String> outgoingHttpHeaders() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated())
            throw new AccessDeniedException("A verified bearer token is required");
        return Map.of("Authorization", "Bearer " + token.getToken().getTokenValue());
    }
}
