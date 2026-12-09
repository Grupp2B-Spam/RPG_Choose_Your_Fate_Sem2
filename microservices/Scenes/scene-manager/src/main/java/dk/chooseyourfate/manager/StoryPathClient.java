package dk.chooseyourfate.manager;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

// For verifying that a player is allowed to acces a scene

@Component
class StoryPathClient {
    private static final String QUERY = """
            query LatestChoice($character: ID!, $after: ID!, $snapshot: ID) {
              storyPath(characterId: $character, afterSequence: $after, snapshotSequence: $snapshot, limit: 1) {
                snapshotSequence
                choices { sequence destinationSceneId }
              }
            }
            """;

    private final RestClient client;

    StoryPathClient(RestClient.Builder builder, @Value("${scene-manager.story-path-url}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        client = builder.baseUrl(url).requestFactory(factory).build();
    }

    Optional<ChoiceDestination> latestChoice(String characterId, String authorization) {
        var variables = new HashMap<>(Map.of("character", characterId, "after", "0"));
        JsonNode page = query(variables, authorization);
        String snapshot = page.path("snapshotSequence").asString("");
        long sequence;
        try {
            sequence = Long.parseLong(snapshot);
        } catch (NumberFormatException invalid) {
            throw unavailable();
        }
        JsonNode choices = page.path("choices");
        if (sequence == 0 && choices.isArray() && choices.isEmpty()) {
            return Optional.empty();
        }
        if (sequence <= 0) {
            throw unavailable();
        }
        if (sequence > 1) {
            // Read only the last choice from the same snapshot, regardless of path length.
            variables.put("after", Long.toString(sequence - 1));
            variables.put("snapshot", snapshot);
            choices = query(variables, authorization).path("choices");
        }
        JsonNode choice = choices.path(0);
        JsonNode destination = choice.path("destinationSceneId");
        if (!snapshot.equals(choice.path("sequence").asString(""))
                || !(destination.isString() || destination.isNull())) {
            throw unavailable();
        }
        return Optional.of(new ChoiceDestination(destination.isNull() ? null : destination.asString()));
    }

    private JsonNode query(Map<String, String> variables, String authorization) {
        JsonNode response;
        try {
            response = client.post().header(HttpHeaders.AUTHORIZATION, authorization)
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("query", QUERY, "variables", variables))
                    .retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException.Unauthorized denied) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid access token");
        } catch (HttpClientErrorException.Forbidden denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access to character history denied");
        } catch (RestClientException failed) {
            throw unavailable();
        }
        if (response == null) {
            throw unavailable();
        }
        for (JsonNode error : response.path("errors")) {
            if ("FORBIDDEN".equals(error.path("extensions").path("code").asString(""))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access to character history denied");
            }
        }
        if (!response.path("errors").isEmpty()) {
            throw unavailable();
        }
        return response.path("data").path("storyPath");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to verify character story path");
    }

    record ChoiceDestination(String sceneId) {}
}
