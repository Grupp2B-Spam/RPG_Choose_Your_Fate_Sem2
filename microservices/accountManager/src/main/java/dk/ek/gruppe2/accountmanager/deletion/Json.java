package dk.ek.gruppe2.accountmanager.deletion;

import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

/**
 * Reads a participant's answer without asking what it called itself.
 *
 * <p>The adapters ask for the body as text and parse it here, rather than letting the HTTP
 * client pick a reader from the response's content type. During an end-to-end run a
 * participant twice answered a step it had already carried out with no usable content
 * type, and the client refused to read a body that was perfectly good JSON. The
 * orchestrator then believed the step had failed while the participant had committed it —
 * the one disagreement a saga must not have, because the compensation it runs is for a
 * step that did happen.
 *
 * <p>The orchestrator also unmarks a participant whose step failed, so that disagreement
 * is survivable now. This keeps it from arising in the first place: these three calls
 * answer in JSON or they do not answer at all, and a header is not the evidence of that.
 */
final class Json {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    /** An empty or blank body is no answer rather than an error; the callers handle null. */
    static Map<?, ?> toMap(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        return MAPPER.readValue(body, Map.class);
    }
}
