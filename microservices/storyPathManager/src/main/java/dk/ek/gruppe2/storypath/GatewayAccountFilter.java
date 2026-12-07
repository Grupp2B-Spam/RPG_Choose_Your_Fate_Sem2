package dk.ek.gruppe2.storypath;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

class GatewayAccountFilter extends OncePerRequestFilter {
    private final String secret;

    GatewayAccountFilter(String secret) {
        this.secret = secret;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var credentials = Collections.list(request.getHeaders("X-Gateway-Secret"));
        var accounts = Collections.list(request.getHeaders("X-Account-Manager-Id"));
        if (credentials.isEmpty() && accounts.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        if (secret.isBlank() || credentials.size() != 1 || request.getHeader("Authorization") != null
                || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
                        credentials.getFirst().getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        Long accountId = accounts.size() == 1 ? parseAccountId(accounts.getFirst()) : null;
        if (accountId == null) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new Account(accountId), null, List.of()));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }

    private static Long parseAccountId(String value) {
        if (value.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException overflow) {
                return null;
            }
        }
        return null;
    }

    record Account(long id) {}
}
