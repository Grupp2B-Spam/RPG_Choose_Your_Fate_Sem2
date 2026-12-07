package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The adapter for StoryPathManager, which serves GraphQL and nothing else.
 *
 * <p>Giving it a REST endpoint for this one feature would have been less code here and a
 * second contract there. The orchestrator does not care: the interface is three
 * synchronous calls, and which wire format answers them is the adapter's business.
 *
 * <p>Character ids go over as strings because StoryPathManager stores them as such; its
 * {@code character_id} is a VARCHAR, not a number, and quietly narrowing it to an int at
 * the boundary would work right up until a character id stopped being numeric.
 */
class GraphQlParticipant implements DeletionParticipant {
    private static final String FIELDS = "{ sagaId affectedRows characterIds }";

    private final Participant name;
    private final RestClient http;
    private final ServiceTokenSource tokens;
    private final String endpoint;

    GraphQlParticipant(Participant name, RestClient http, ServiceTokenSource tokens, String baseUri) {
        this.name = name;
        this.http = http;
        this.tokens = tokens;
        this.endpoint = baseUri.replaceAll("/+$", "") + "/graphql";
    }

    @Override
    public Participant name() {
        return name;
    }

    @Override
    public MarkResult mark(Command command) {
        var data = call("markForDeletion", command);
        return new MarkResult(characterIds(data), affectedRows(data));
    }

    @Override
    public void unmark(Command command) {
        call("unmarkForDeletion", command);
    }

    @Override
    public PurgeResult purge(Command command) {
        return new PurgeResult(affectedRows(call("purgeDeleted", command)));
    }

    private Map<?, ?> call(String mutation, Command command) {
        var input = new HashMap<String, Object>();
        input.put("sagaId", command.sagaId().toString());
        input.put("ownerSubject", command.ownerSubject());
        input.put("legacyAccountId", command.legacyAccountId());
        input.put("characterIds", command.characterIds().stream().map(String::valueOf).toList());

        var request = Map.of(
                "query", "mutation Deletion($input: DeletionCommand!) { "
                        + mutation + "(input: $input) " + FIELDS + " }",
                "variables", Map.of("input", input));

        Map<?, ?> response;
        try {
            response = Json.toMap(http.post().uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.bearer())
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(String.class));
        } catch (RuntimeException failure) {
            throw new ParticipantException(name + " could not run " + mutation + ": " + failure.getMessage(), failure);
        }

        // GraphQL answers 200 with an errors array, so a transport-level check is not
        // enough: a step that "succeeded" with errors would leave data marked for a saga
        // that believes it compensated.
        if (response == null) {
            throw new ParticipantException(name + " returned an empty response to " + mutation);
        }
        if (response.get("errors") instanceof List<?> errors && !errors.isEmpty()) {
            throw new ParticipantException(name + " rejected " + mutation + ": " + errors);
        }
        if (!(response.get("data") instanceof Map<?, ?> data) || !(data.get(mutation) instanceof Map<?, ?> result)) {
            throw new ParticipantException(name + " returned no data for " + mutation);
        }
        return result;
    }

    private static int affectedRows(Map<?, ?> result) {
        return result.get("affectedRows") instanceof Number rows ? rows.intValue() : 0;
    }

    private static List<Integer> characterIds(Map<?, ?> result) {
        if (!(result.get("characterIds") instanceof List<?> values)) {
            return List.of();
        }
        var ids = new ArrayList<Integer>(values.size());
        for (Object value : values) {
            try {
                ids.add(Integer.parseInt(String.valueOf(value)));
            } catch (NumberFormatException notNumeric) {
                // Only CharacterManager's answer feeds the next step, so a non-numeric id
                // here is information the orchestrator does not need rather than an error.
            }
        }
        return ids;
    }
}
