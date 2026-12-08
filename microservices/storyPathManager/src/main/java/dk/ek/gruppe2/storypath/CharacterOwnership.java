package dk.ek.gruppe2.storypath;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/** Uses CharacterManager's owner-scoped lookup with the caller's verified token. */
@Service
class CharacterOwnership {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final URI base;

    CharacterOwnership(@Value("${storypath.character-manager-url:http://localhost:8010}") String baseUrl) {
        base = URI.create(baseUrl.replaceAll("/+$", ""));
        if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !("http".equalsIgnoreCase(base.getScheme()) || "https".equalsIgnoreCase(base.getScheme())))
            throw new IllegalArgumentException("Invalid CharacterManager URL");
    }

    void requireOwner(String characterId, Jwt caller) {
        if (characterId == null || !characterId.matches("[1-9][0-9]{0,9}"))
            throw new AccessDeniedException("Access to character history denied");
        try {
            if (Long.parseLong(characterId) > Integer.MAX_VALUE) throw new AccessDeniedException("Access to character history denied");
            var request = HttpRequest.newBuilder(URI.create(base + "/choose-your-fate/characters/" + characterId))
                    .timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer " + caller.getTokenValue())
                    .header("X-API-VERSION", "1").GET().build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 403 || status == 404 || status == 401)
                throw new AccessDeniedException("Access to character history denied");
            if (status != 200) throw new IllegalStateException("CharacterManager ownership lookup failed");
        } catch (IOException e) {
            throw new IllegalStateException("CharacterManager ownership lookup unavailable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("CharacterManager ownership lookup interrupted", e);
        }
    }
}
