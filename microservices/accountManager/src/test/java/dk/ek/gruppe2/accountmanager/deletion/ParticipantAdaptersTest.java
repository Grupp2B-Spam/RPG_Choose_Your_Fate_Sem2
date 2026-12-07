package dk.ek.gruppe2.accountmanager.deletion;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the orchestrator actually puts on the wire.
 *
 * <p>The saga's own tests run against stub participants, which proves the state machine
 * and proves nothing about the three adapters: a wrong path, a missing bearer token or a
 * field name that does not match the participant's would pass every one of them and fail
 * on the first real deletion. The participants' own tests pin their end of the same
 * contract, so between the two the shape is covered without a running system.
 *
 * <p>A throwaway HTTP server stands in for the participants and for Keycloak. It is the
 * JDK's own, so this needs neither Docker nor a port anybody else is using.
 */
class ParticipantAdaptersTest {
    private static final UUID SAGA = UUID.fromString("3f3a1e2c-0b4d-4a8e-9c7f-2d1b6a5e4c30");
    private static final String OWNER = "11111111-2222-3333-4444-555555555555";

    private HttpServer server;
    private String baseUri;
    private RestClient http;
    private ServiceTokenSource tokens;

    private final List<Call> calls = new ArrayList<>();
    private volatile int status = 200;
    private volatile String reply = "{}";
    /** Null means the answer arrives with no content type at all, which has happened. */
    private volatile String contentType = "application/json";

    private record Call(String method, String path, String authorization, String body) {}

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        baseUri = "http://127.0.0.1:" + server.getAddress().getPort();
        http = RestClient.builder().build();
        tokens = new ServiceTokenSource(http, baseUri + "/realms/choose-your-fate",
                "account-manager", "a-secret");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body;
        try (InputStream in = exchange.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        calls.add(new Call(exchange.getRequestMethod(), path,
                exchange.getRequestHeaders().getFirst("Authorization"), body));

        String answer;
        int code;
        if (path.endsWith("/protocol/openid-connect/token")) {
            // Two credentials, told apart by the scope asked for: the admin API needs its
            // own audience, and the participants must not be handed a token that carries it.
            String issued = body.contains("scope=" + ServiceTokenSource.ADMIN_API_SCOPE)
                    ? "admin-token" : "service-token";
            answer = "{\"access_token\":\"" + issued + "\",\"expires_in\":300}";
            code = 200;
        } else {
            answer = reply;
            code = status;
        }
        byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
        if (contentType != null) {
            exchange.getResponseHeaders().add("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private Call participantCall() {
        return calls.stream().filter(call -> !call.path().contains("openid-connect"))
                .findFirst().orElseThrow(() -> new AssertionError("The adapter called nothing but the token endpoint"));
    }

    private DeletionParticipant.Command command() {
        return new DeletionParticipant.Command(SAGA, OWNER, null, List.of(7, 9));
    }

    @Test
    void theRestAdapterPostsTheStepUnderInternalDeletionWithAServiceToken() {
        reply = "{\"sagaId\":\"" + SAGA + "\",\"characterIds\":[7,9],\"affectedRows\":4}";
        var participant = new RestParticipant(Participant.CHARACTER_MANAGER, http, tokens, baseUri);

        var result = participant.mark(command());

        var call = participantCall();
        assertThat(call.method()).isEqualTo("POST");
        assertThat(call.path()).isEqualTo("/internal/deletion/mark");
        assertThat(call.authorization()).isEqualTo("Bearer service-token");
        assertThat(call.body()).contains("\"sagaId\":\"" + SAGA + "\"")
                .contains("\"ownerSubject\":\"" + OWNER + "\"")
                .contains("\"characterIds\":[7,9]");
        assertThat(result.characterIds()).containsExactly(7, 9);
        assertThat(result.affectedRows()).isEqualTo(4);
        // A participant has no use for the admin API, so its token does not reach for it.
        assertThat(calls.getFirst().body()).doesNotContain("scope=");
    }

    @Test
    void unmarkAndPurgeAreTheSameContractUnderTheirOwnPaths() {
        reply = "{\"sagaId\":\"" + SAGA + "\",\"characterIds\":[],\"affectedRows\":2}";
        var participant = new RestParticipant(Participant.RECAP_MANAGER, http, tokens, baseUri + "/");

        participant.unmark(command());
        assertThat(participantCall().path()).isEqualTo("/internal/deletion/unmark");

        calls.clear();
        assertThat(participant.purge(command()).affectedRows()).isEqualTo(2);
        assertThat(participantCall().path()).isEqualTo("/internal/deletion/purge");
    }

    @Test
    void aParticipantThatRefusesIsAFailedStepRatherThanAnEscapingHttpError() {
        status = 500;
        reply = "{\"error\":\"no\"}";
        var participant = new RestParticipant(Participant.CHARACTER_MANAGER, http, tokens, baseUri);

        assertThatThrownBy(() -> participant.mark(command()))
                .isInstanceOf(DeletionParticipant.ParticipantException.class)
                .hasMessageContaining("CHARACTER_MANAGER");
    }

    @Test
    void theGraphQlAdapterSendsTheMutationAndReadsTheResultOutOfTheDataField() {
        reply = """
                {"data":{"markForDeletion":{"sagaId":"%s","affectedRows":3,"characterIds":["7","9"]}}}
                """.formatted(SAGA);
        var participant = new GraphQlParticipant(Participant.STORY_PATH_MANAGER, http, tokens, baseUri);

        var result = participant.mark(command());

        var call = participantCall();
        assertThat(call.path()).isEqualTo("/graphql");
        assertThat(call.authorization()).isEqualTo("Bearer service-token");
        assertThat(call.body()).contains("markForDeletion(input: $input)")
                // StoryPathManager stores character ids as strings, so they go over as strings.
                .contains("\"characterIds\":[\"7\",\"9\"]");
        assertThat(result.characterIds()).containsExactly(7, 9);
        assertThat(result.affectedRows()).isEqualTo(3);
    }

    @Test
    void aGraphQlErrorsArrayIsAFailedStepEvenThoughTheRequestSucceeded() {
        reply = "{\"errors\":[{\"message\":\"Forbidden\"}],\"data\":null}";
        var participant = new GraphQlParticipant(Participant.STORY_PATH_MANAGER, http, tokens, baseUri);

        assertThatThrownBy(() -> participant.purge(command()))
                .isInstanceOf(DeletionParticipant.ParticipantException.class)
                .hasMessageContaining("Forbidden");
    }

    @Test
    void ananswerWithNoContentTypeIsStillRead() {
        // Seen twice in one end-to-end run: the participant did the work and answered JSON,
        // and the client would not read it because the header did not say so. The step was
        // recorded as failed while the rows stayed marked.
        contentType = null;
        reply = "{\"sagaId\":\"" + SAGA + "\",\"characterIds\":[7],\"affectedRows\":1}";
        var rest = new RestParticipant(Participant.CHARACTER_MANAGER, http, tokens, baseUri);

        assertThat(rest.mark(command()).characterIds()).containsExactly(7);

        calls.clear();
        reply = "{\"data\":{\"purgeDeleted\":{\"sagaId\":\"" + SAGA + "\",\"affectedRows\":5,\"characterIds\":[]}}}";
        var graphQl = new GraphQlParticipant(Participant.STORY_PATH_MANAGER, http, tokens, baseUri);
        assertThat(graphQl.purge(command()).affectedRows()).isEqualTo(5);
    }

    @Test
    void theIdentityAdminAddressesTheUserByTheSubjectItAlreadyHas() {
        reply = "";
        var identities = new KeycloakIdentityAdmin(http, tokens, baseUri + "/realms/choose-your-fate");

        identities.disable(OWNER);
        var disable = participantCall();
        assertThat(disable.method()).isEqualTo("PUT");
        assertThat(disable.path()).isEqualTo("/admin/realms/choose-your-fate/users/" + OWNER);
        assertThat(disable.body()).contains("\"enabled\":false");
        // Keycloak 26.8 refuses an admin call whose token lacks this scope, with a 401 that
        // says nothing about scopes and looks like a missing role.
        assertThat(disable.authorization()).isEqualTo("Bearer admin-token");
        assertThat(calls.getFirst().body()).contains("scope=" + ServiceTokenSource.ADMIN_API_SCOPE);

        calls.clear();
        identities.delete(OWNER);
        assertThat(participantCall().method()).isEqualTo("DELETE");
    }

    @Test
    void reEnablingAUserThatIsAlreadyGoneIsNotACompensationFailure() {
        status = 404;
        reply = "{\"error\":\"User not found\"}";
        var identities = new KeycloakIdentityAdmin(http, tokens, baseUri + "/realms/choose-your-fate");

        identities.enable(OWNER);

        // ...but a 404 on the way in means the saga never locked the identity it thinks it did.
        assertThatThrownBy(() -> identities.disable(OWNER))
                .isInstanceOf(IdentityAdmin.IdentityAdminException.class);
    }

    @Test
    void theServiceTokenIsFetchedOnceAndReusedAcrossSteps() {
        reply = "{\"sagaId\":\"" + SAGA + "\",\"characterIds\":[],\"affectedRows\":0}";
        var participant = new RestParticipant(Participant.RECAP_MANAGER, http, tokens, baseUri);

        participant.mark(command());
        participant.unmark(command());
        participant.purge(command());

        var tokenRequests = new AtomicInteger();
        calls.stream().filter(call -> call.path().contains("openid-connect"))
                .forEach(call -> tokenRequests.incrementAndGet());
        assertThat(tokenRequests.get()).isEqualTo(1);
    }
}
