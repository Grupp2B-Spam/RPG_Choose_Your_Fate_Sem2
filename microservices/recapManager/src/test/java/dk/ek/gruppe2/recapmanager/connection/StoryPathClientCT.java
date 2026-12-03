package dk.ek.gruppe2.recapmanager.connection;

import dk.ek.gruppe2.recapmanager.config.StoryPathProperties;
import dk.ek.gruppe2.recapmanager.grpc.storypath.v1.*;
import dk.ek.gruppe2.recapmanager.storypath.GrpcJourneyHistoryClient;
import io.grpc.*;
import io.grpc.inprocess.*;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.security.authentication.BadCredentialsException;
import static org.assertj.core.api.Assertions.*;

class StoryPathClientCT {
    private Server server;
    private ManagedChannel channel;
    private final List<String> tokens = new ArrayList<>();
    private final List<String> accounts = new ArrayList<>();

    @AfterEach void shutdown() {
        SecurityContextHolder.clearContext();
        if (channel != null) channel.shutdownNow();
        if (server != null) server.shutdownNow();
    }

    @Test void eachPageUsesTheCallerTokenAndTheNextRequestUsesItsOwnToken() throws Exception {
        var client = start(new StoryPathServiceGrpc.StoryPathServiceImplBase() {
            @Override public void getChoicesAfter(GetChoicesAfterRequest request,
                                                  StreamObserver<GetChoicesAfterResponse> response) {
                long sequence = request.getAfterSequence() + 1;
                response.onNext(GetChoicesAfterResponse.newBuilder().setCharacterId(1).setAccountId("42").setSnapshotSequence(2)
                        .addChoices(PathChoice.newBuilder().setSequence(sequence).setChoiceId((int) sequence)
                                .setDescription("A journey entry"))
                        .setHasMore(sequence < 2).build());
                response.onCompleted();
            }
        });
        authenticate("first-token");
        assertThat(client.fetchAfter(1, 0).choices()).hasSize(2);
        authenticate("second-token");
        assertThat(client.fetchAfter(1, 0).choices()).hasSize(2);
        assertThat(tokens).containsExactly("first-token", "first-token",
                "second-token", "second-token");
        assertThat(accounts).containsExactly("42:null", "42:null", "42:null", "42:null");
    }

    @Test void missingAuthenticationMakesNoRpc() throws Exception {
        var client = start(new StoryPathServiceGrpc.StoryPathServiceImplBase() {});
        assertThatThrownBy(() -> client.fetchAfter(1, 0)).isInstanceOf(AccessDeniedException.class);
        assertThat(tokens).isEmpty();
    }

    @Test void unauthenticatedRpcIsNotReportedAsAServiceOutage() throws Exception {
        var client = failingClient(Status.UNAUTHENTICATED);
        authenticate("token");
        assertThatThrownBy(() -> client.fetchAfter(1, 0)).isInstanceOf(BadCredentialsException.class);
    }

    @Test void deniedRpcIsNotReportedAsAServiceOutage() throws Exception {
        var client = failingClient(Status.PERMISSION_DENIED);
        authenticate("token");
        assertThatThrownBy(() -> client.fetchAfter(1, 0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test void emptyHistoryStillCarriesTheOwningAccount() throws Exception {
        var client = start(new StoryPathServiceGrpc.StoryPathServiceImplBase() {
            @Override public void getChoicesAfter(GetChoicesAfterRequest request,
                                                  StreamObserver<GetChoicesAfterResponse> response) {
                response.onNext(GetChoicesAfterResponse.newBuilder().setCharacterId(1)
                        .setAccountId("42").setSnapshotSequence(request.getAfterSequence()).build());
                response.onCompleted();
            }
        });
        authenticate("token");
        var history = client.fetchAfter(1, 2);
        assertThat(history.characterId()).isEqualTo(1);
        assertThat(history.accountId()).isEqualTo("42");
        assertThat(history.choices()).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "changed-between-pages"})
    void missingOrChangingOwnerCannotProduceACompleteHistory(String nextOwner) throws Exception {
        var client = start(new StoryPathServiceGrpc.StoryPathServiceImplBase() {
            @Override public void getChoicesAfter(GetChoicesAfterRequest request,
                                                  StreamObserver<GetChoicesAfterResponse> response) {
                boolean first = request.getAfterSequence() == 0;
                response.onNext(GetChoicesAfterResponse.newBuilder().setCharacterId(1).setSnapshotSequence(2)
                        .setAccountId(first ? "42" : nextOwner).setHasMore(first)
                        .addChoices(PathChoice.newBuilder().setSequence(first ? 1 : 2).setChoiceId(1)
                                .setDescription("An entry")).build());
                response.onCompleted();
            }
        });
        authenticate("token");
        assertThatThrownBy(() -> client.fetchAfter(1, 0))
                .isInstanceOf(dk.ek.gruppe2.recapmanager.exception.StoryPathException.class);
    }

    private GrpcJourneyHistoryClient failingClient(Status status) throws Exception {
        return start(new StoryPathServiceGrpc.StoryPathServiceImplBase() {
            @Override public void getChoicesAfter(GetChoicesAfterRequest request,
                                                  StreamObserver<GetChoicesAfterResponse> response) {
                response.onError(status.asRuntimeException());
            }
        });
    }

    private GrpcJourneyHistoryClient start(BindableService service) throws Exception {
        String name = InProcessServerBuilder.generateName();
        ServerInterceptor interceptor = new ServerInterceptor() {
            @Override public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                    Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                tokens.add(headers.get(Metadata.Key.of("x-gateway-secret", Metadata.ASCII_STRING_MARSHALLER)));
                accounts.add(headers.get(Metadata.Key.of("x-account-manager-id", Metadata.ASCII_STRING_MARSHALLER)) + ":"
                        + headers.get(Metadata.Key.of("x-account-roles", Metadata.ASCII_STRING_MARSHALLER)));
                return next.startCall(call, headers);
            }
        };
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(ServerInterceptors.intercept(service, interceptor)).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        return new GrpcJourneyHistoryClient(StoryPathServiceGrpc.newBlockingStub(channel), new StoryPathProperties());
    }

    private void authenticate(String value) {
        SecurityContextHolder.getContext().setAuthentication(dk.ek.gruppe2.recapmanager.security.GatewayIdentity.authenticate(value, "42", value));
    }
}
