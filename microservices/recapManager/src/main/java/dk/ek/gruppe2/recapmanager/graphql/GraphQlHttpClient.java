package dk.ek.gruppe2.recapmanager.graphql;

import dk.ek.gruppe2.recapmanager.security.GatewayIdentity;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Authenticated internal GraphQL transport. Partial data is never a successful read. */
public final class GraphQlHttpClient {
    private final HttpClient http;
    private final ObjectMapper json;
    private final URI endpoint;
    public GraphQlHttpClient(HttpClient http, String url, ObjectMapper json) {
        this.http = http; this.json = json; endpoint = URI.create(url);
        if (endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                || !("https".equalsIgnoreCase(endpoint.getScheme()) || "http".equalsIgnoreCase(endpoint.getScheme())))
            throw new IllegalArgumentException("GraphQL URL must be an absolute HTTP(S) URL without credentials or fragment");
        if (http.followRedirects() != HttpClient.Redirect.NEVER)
            throw new IllegalArgumentException("Internal GraphQL clients must not follow redirects");
    }
    public JsonNode execute(String operation, String query, Map<String, ?> variables, long deadlineMillis) {
        var headers = GatewayIdentity.outgoingHttpHeaders();
        try {
            var builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(deadlineMillis))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/graphql-response+json, application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                            Map.of("operationName", operation, "query", query, "variables", variables)), StandardCharsets.UTF_8));
            headers.forEach(builder::header);
            var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 401) throw new BadCredentialsException("GraphQL service rejected the internal credential");
            if (response.statusCode() == 403) throw new AccessDeniedException("GraphQL service denied access");
            boolean success = response.statusCode() >= 200 && response.statusCode() < 300;
            String type = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
            if (!(type.equals("application/graphql-response+json") || (success && type.equals("application/json"))))
                throw new GraphQlException("Invalid GraphQL HTTP response");
            var envelope = json.readTree(response.body());
            if (envelope == null || !envelope.isObject()) throw new GraphQlException("Invalid GraphQL response envelope");
            var errors = envelope.get("errors");
            if (errors != null) {
                if (!errors.isArray()) throw new GraphQlException("Malformed GraphQL errors");
                for (var error : errors) {
                    String code = error.path("extensions").path("code").asString("");
                    if (code.equals("UNAUTHENTICATED")) throw new BadCredentialsException("GraphQL service rejected the internal credential");
                    if (code.equals("FORBIDDEN")) throw new AccessDeniedException("GraphQL service denied access");
                }
                if (!errors.isEmpty()) throw new GraphQlException("GraphQL response contains errors");
            }
            var data = envelope.get("data");
            if (!success || data == null || !data.isObject()) throw new GraphQlException("GraphQL response contains no complete data");
            return data;
        } catch (HttpTimeoutException exception) {
            throw new GraphQlException.TimedOut(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new GraphQlException("GraphQL request interrupted", exception);
        } catch (IOException | JacksonException exception) {
            throw new GraphQlException("GraphQL request failed", exception);
        }
    }
}
