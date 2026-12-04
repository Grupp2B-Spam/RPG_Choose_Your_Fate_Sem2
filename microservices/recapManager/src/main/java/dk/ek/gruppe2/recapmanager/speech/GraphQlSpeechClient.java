package dk.ek.gruppe2.recapmanager.speech;

import dk.ek.gruppe2.recapmanager.config.SpeechProperties;
import dk.ek.gruppe2.recapmanager.graphql.GraphQlException;
import dk.ek.gruppe2.recapmanager.graphql.GraphQlHttpClient;
import java.net.http.HttpClient;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

public class GraphQlSpeechClient implements SpeechClient {
    private static final String MUTATION = """
            mutation GetOrCreateSpeech($text: String!, $waitMillis: Int!) {
              getOrCreateSpeech(text: $text, waitMillis: $waitMillis) { contentHash status audioUrl }
            }
            """;
    private final GraphQlHttpClient client;
    private final SpeechProperties properties;
    public GraphQlSpeechClient(HttpClient http, SpeechProperties properties, ObjectMapper json) {
        client = new GraphQlHttpClient(http, properties.getUrl(), json); this.properties = properties;
    }
    @Override public SpeechResponse getOrCreate(SpeechRequest request) {
        var response = client.execute("GetOrCreateSpeech", MUTATION,
                Map.of("text", request.text(), "waitMillis", request.waitMillis()),
                request.waitMillis() + properties.getDeadlineGraceMillis()).path("getOrCreateSpeech");
        if (!response.isObject() || !response.path("contentHash").isString()
                || !response.path("status").isString() || !response.path("audioUrl").isString())
            throw new GraphQlException("TTS returned malformed speech data");
        return new SpeechResponse(response.path("contentHash").asString(), SpeechStatus.valueOf(response.path("status").asString()),
                response.path("audioUrl").asString());
    }
}
