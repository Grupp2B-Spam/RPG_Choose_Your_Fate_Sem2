package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The adapter for participants that already speak REST: CharacterManager and RecapManager.
 *
 * <p>One class for both, because the contract is the same three calls and inventing two
 * shapes for it would make the orchestrator's job look harder than it is.
 */
class RestParticipant implements DeletionParticipant {
    private final Participant name;
    private final RestClient http;
    private final ServiceTokenSource tokens;
    private final String baseUri;

    RestParticipant(Participant name, RestClient http, ServiceTokenSource tokens, String baseUri) {
        this.name = name;
        this.http = http;
        this.tokens = tokens;
        this.baseUri = baseUri.replaceAll("/+$", "") + "/internal/deletion/";
    }

    @Override
    public Participant name() {
        return name;
    }

    @Override
    public MarkResult mark(Command command) {
        var body = call("mark", command);
        return new MarkResult(characterIds(body), affectedRows(body));
    }

    @Override
    public void unmark(Command command) {
        call("unmark", command);
    }

    @Override
    public PurgeResult purge(Command command) {
        return new PurgeResult(affectedRows(call("purge", command)));
    }

    private Map<?, ?> call(String step, Command command) {
        var payload = new HashMap<String, Object>();
        payload.put("sagaId", command.sagaId().toString());
        payload.put("ownerSubject", command.ownerSubject());
        payload.put("legacyAccountId", command.legacyAccountId());
        payload.put("characterIds", command.characterIds());
        try {
            String body = http.post().uri(baseUri + step)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.bearer())
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            return Json.toMap(body);
        } catch (RuntimeException failure) {
            // Refusal, timeout and unreachable are the same thing to the saga: this step
            // did not happen, so the ones before it have to be undone.
            throw new ParticipantException(name + " could not " + step + ": " + failure.getMessage(), failure);
        }
    }

    private static int affectedRows(Map<?, ?> body) {
        return body != null && body.get("affectedRows") instanceof Number rows ? rows.intValue() : 0;
    }

    private static List<Integer> characterIds(Map<?, ?> body) {
        if (body == null || !(body.get("characterIds") instanceof List<?> values)) {
            return List.of();
        }
        var ids = new ArrayList<Integer>(values.size());
        for (Object value : values) {
            if (value instanceof Number number) {
                ids.add(number.intValue());
            } else if (value != null) {
                ids.add(Integer.parseInt(value.toString()));
            }
        }
        return ids;
    }
}
