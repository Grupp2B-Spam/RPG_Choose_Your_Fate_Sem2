package storypath;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

public record Choice(String eventId, String occurredAt, String characterId, String sceneId,
                     BigInteger sceneVersion, String choiceId, String choiceLabel, String beat,
                     String destinationSceneId) {
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx")
            .withZone(ZoneOffset.UTC);

    static Choice parse(JsonNode event) {
        if (event == null || !"player-choice.made".equals(text(event, "eventType"))
                || !event.path("schemaVersion").isIntegralNumber()
                || !BigInteger.ONE.equals(event.get("schemaVersion").bigIntegerValue()))
            throw new IllegalArgumentException("Unsupported event");
        String rawId = text(event, "eventId");
        String id = UUID.fromString(rawId).toString();
        if (!id.equalsIgnoreCase(rawId)) throw new IllegalArgumentException("Invalid UUID");
        JsonNode p = event.path("payload");
        JsonNode version = p.path("sceneVersion");
        if (!version.isIntegralNumber() || version.bigIntegerValue().signum() <= 0)
            throw new IllegalArgumentException("Invalid sceneVersion");
        return new Choice(id, UTC.format(OffsetDateTime.parse(text(event, "occurredAt"))),
                text(p,"characterId"), identifier(p,"sceneId"), version.bigIntegerValue(), identifier(p,"choiceId"),
                text(p,"choiceLabel"), text(p,"beat"), identifier(p,"destinationSceneId"));
    }

    private static String text(JsonNode obj, String key) {
        if (!obj.path(key).isTextual()) throw new IllegalArgumentException("Invalid " + key);
        return obj.get(key).textValue();
    }

    private static String identifier(JsonNode obj, String key) {
        return obj.path(key).isIntegralNumber() ? obj.get(key).asText() : text(obj, key);
    }
}
