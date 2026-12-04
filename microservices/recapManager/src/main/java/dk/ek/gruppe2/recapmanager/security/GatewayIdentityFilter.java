package dk.ek.gruppe2.recapmanager.security;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
public final class GatewayIdentityFilter extends OncePerRequestFilter {
    private final String secret;
    public GatewayIdentityFilter(String secret) { this.secret = secret; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                               FilterChain chain) throws ServletException, IOException {
        var credentials = Collections.list(request.getHeaders("X-Gateway-Secret"));
        var ids = Collections.list(request.getHeaders("X-Account-Manager-Id"));
        if (credentials.isEmpty() && ids.isEmpty()) { chain.doFilter(request, response); return; }
        try {
            if (credentials.size() != 1) throw new BadCredentialsException("Exactly one internal credential required");
            var identity = GatewayIdentity.authenticate(credentials.getFirst(), ids.size() == 1 ? ids.getFirst() : null, secret);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(identity);
            SecurityContextHolder.setContext(context);
        } catch (BadCredentialsException denied) {
            SecurityContextHolder.clearContext(); response.sendError(HttpServletResponse.SC_UNAUTHORIZED); return;
        } catch (AccessDeniedException denied) {
            SecurityContextHolder.clearContext(); response.sendError(HttpServletResponse.SC_FORBIDDEN); return;
        }
        chain.doFilter(request, response);
    }
}
