package dk.ek.gruppe2.storypath;

import java.time.OffsetDateTime;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record ChoiceEvent(String eventId, String occurredAt, String characterId, String sceneId,
                   long sceneVersion, String choiceId, String choiceLabel, String beat,
                   String destinationSceneId) {

    static ChoiceEvent parse(JsonNode envelope) {
        if (envelope == null || !envelope.isObject()) {
            throw new IllegalArgumentException("Expected a JSON event object");
        }
        JsonNode version = envelope.path("schemaVersion");
        if (!ChoiceConsumer.ROUTING_KEY.equals(envelope.path("eventType").stringValue(null))
                || !version.isIntegralNumber() || !version.canConvertToInt() || version.intValue() != 1) {
            throw new IllegalArgumentException("Expected a version 1 player-choice.made event");
        }

        JsonNode payload = envelope.path("payload");
        if (!payload.isObject() || !payload.has("destinationSceneId")) {
            throw new IllegalArgumentException("Expected a choice payload with destinationSceneId");
        }
        JsonNode sceneVersion = payload.path("sceneVersion");
        if (!sceneVersion.isIntegralNumber() || !sceneVersion.canConvertToLong() || sceneVersion.longValue() <= 0) {
            throw new IllegalArgumentException("Expected a positive sceneVersion");
        }

        String suppliedId = text(envelope, "eventId");
        String eventId = UUID.fromString(suppliedId).toString();
        if (!eventId.equalsIgnoreCase(suppliedId)) {
            throw new IllegalArgumentException("Expected a UUID eventId");
        }
        String timestamp = OffsetDateTime.parse(text(envelope, "occurredAt")).toInstant().toString();
        return new ChoiceEvent(eventId, timestamp, identifier(payload, "characterId"),
                identifier(payload, "sceneId"), sceneVersion.longValue(), identifier(payload, "choiceId"),
                text(payload, "choiceLabel"), text(payload, "beat"),
                payload.path("destinationSceneId").isNull() ? null : identifier(payload, "destinationSceneId"));
    }

    private static String text(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Expected text for " + field);
        }
        return value.stringValue();
    }

    private static String identifier(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() && !value.isIntegralNumber()) {
            throw new IllegalArgumentException("Expected an identifier for " + field);
        }
        return requireIdentifier(value.asString(), field);
    }

    static String requireIdentifier(String value, String field) {
        if (value.isBlank() || value.codePointCount(0, value.length()) > 255) {
            throw new IllegalArgumentException("Expected a nonblank " + field + " of at most 255 characters");
        }
        return value;
    }
}
