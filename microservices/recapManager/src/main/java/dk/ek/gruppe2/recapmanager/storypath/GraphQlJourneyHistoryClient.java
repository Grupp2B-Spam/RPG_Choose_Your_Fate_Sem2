package dk.ek.gruppe2.recapmanager.storypath;

import dk.ek.gruppe2.recapmanager.config.StoryPathProperties;
import dk.ek.gruppe2.recapmanager.exception.StoryPathException;
import dk.ek.gruppe2.recapmanager.graphql.GraphQlException;
import dk.ek.gruppe2.recapmanager.graphql.GraphQlHttpClient;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** GraphQL transport for the same read-only, checkpoint-bounded journey snapshot. */
public class GraphQlJourneyHistoryClient implements JourneyHistoryClient {
    private static final String QUERY = """
            query GetChoicesAfter($characterId: Int!, $afterSequence: Long!, $pageSize: Int!, $snapshotSequence: Long!) {
              getChoicesAfter(characterId: $characterId, afterSequence: $afterSequence,
                              pageSize: $pageSize, snapshotSequence: $snapshotSequence) {
                characterId ownerSubject snapshotSequence hasMore
                choices { sequence choiceId fromScene toScene description consequence storyWeight }
              }
            }
            """;
    private final GraphQlHttpClient client;
    private final StoryPathProperties properties;

    public GraphQlJourneyHistoryClient(HttpClient http, StoryPathProperties properties, ObjectMapper json) {
        this.properties = properties;
        client = new GraphQlHttpClient(http, properties.getUrl(), json);
    }

    @Override public JourneyHistory fetchAfter(int characterId, long afterSequence) {
        if (characterId <= 0 || afterSequence < 0) throw new IllegalArgumentException("Invalid character/checkpoint");
        List<JourneyChoice> choices = new ArrayList<>();
        long cursor = afterSequence;
        long snapshot = 0;
        String ownerSubject = null;
        try {
            for (int page = 0; page < properties.getMaxPages(); page++) {
                var response = readPage(characterId, cursor, snapshot);
                long returnedSnapshot = sequence(response, "snapshotSequence");
                String returnedOwner = text(response, "ownerSubject");
                var entries = response.get("choices");
                var more = response.get("hasMore");
                if (integer(response, "characterId") != characterId || returnedSnapshot < cursor
                        || (page > 0 && returnedSnapshot != snapshot) || returnedOwner.isBlank()
                        || (page > 0 && !returnedOwner.equals(ownerSubject))
                        || entries == null || !entries.isArray() || entries.size() > properties.getPageSize()
                        || more == null || !more.isBoolean()) {
                    throw new StoryPathException("StoryPathManager returned an invalid snapshot");
                }
                snapshot = returnedSnapshot;
                ownerSubject = returnedOwner;
                for (var entry : entries) {
                    long next = sequence(entry, "sequence");
                    if (next <= cursor || next > snapshot) {
                        throw new StoryPathException("StoryPathManager returned unordered/replayed entries");
                    }
                    choices.add(new JourneyChoice(next, integer(entry, "choiceId"), text(entry, "fromScene"),
                            text(entry, "toScene"), text(entry, "description"), text(entry, "consequence"), integer(entry, "storyWeight")));
                    cursor = next;
                }
                if (!more.asBoolean()) {
                    if (cursor != snapshot) throw new StoryPathException("StoryPathManager returned an incomplete snapshot");
                    return new JourneyHistory(characterId, ownerSubject, choices);
                }
                if (entries.isEmpty() || cursor >= snapshot) throw new StoryPathException("StoryPathManager pagination made no progress");
            }
            throw new StoryPathException("StoryPathManager exceeded the configured page limit");
        } catch (GraphQlException | IllegalArgumentException exception) {
            throw new StoryPathException("Could not retrieve a complete journey snapshot from StoryPathManager", exception);
        }
    }

    private JsonNode readPage(int characterId, long cursor, long snapshot) {
        var variables = Map.of("characterId", characterId, "afterSequence", Long.toString(cursor),
                "pageSize", properties.getPageSize(), "snapshotSequence", Long.toString(snapshot));
        var page = client.execute("GetChoicesAfter", QUERY, variables, properties.getDeadlineMillis()).path("getChoicesAfter");
        if (!page.isObject()) throw new StoryPathException("StoryPathManager did not return a complete journey page");
        return page;
    }

    private static String text(JsonNode object, String field) {
        var value = object.get(field);
        if (value == null || !value.isString()) throw new StoryPathException("StoryPathManager returned an invalid " + field);
        return value.asString();
    }

    private static int integer(JsonNode object, String field) {
        var value = object.get(field);
        if (value == null || !value.isIntegralNumber()) throw new StoryPathException("StoryPathManager returned an invalid " + field);
        return Integer.parseInt(value.toString());
    }

    private static long sequence(JsonNode object, String field) {
        var value = object.get(field);
        if (value == null || !(value.isString() || value.isIntegralNumber())) {
            throw new StoryPathException("StoryPathManager returned an invalid " + field);
        }
        String decimal = value.isString() ? value.asString() : value.toString();
        if (!decimal.matches("0|[1-9][0-9]*")) throw new StoryPathException("StoryPathManager returned an invalid " + field);
        return Long.parseLong(decimal);
    }
}
