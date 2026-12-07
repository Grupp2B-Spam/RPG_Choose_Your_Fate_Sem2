package dk.ek.gruppe2.chooseyourfate.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public final class GatewayIdentity {

    private GatewayIdentity() {}

    public static String subject() {
        return subject(SecurityContextHolder.getContext().getAuthentication());
    }

    public static String subject(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken token)
                || !token.isAuthenticated()
                || !validOwnerSubject(token.getToken().getSubject())) {
            throw new AccessDeniedException(
                    "A verified Keycloak subject is required");
        }

        return token.getToken().getSubject();
    }

    public static boolean validOwnerSubject(String value) {
        return value != null
                && !value.isBlank()
                && value.length() <= 128
                && value.chars().allMatch(c -> c >= 33 && c <= 126);
    }
}