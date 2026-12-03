package dk.ek.gruppe2.ttsmanager.controller;

import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;

import dk.ek.gruppe2.ttsmanager.grpc.speech.v1.*;
import io.grpc.*;
import io.grpc.stub.StreamObserver;

public final class SpeechRpc extends SpeechServiceGrpc.SpeechServiceImplBase {
    private final SpeechLookup lookup;
    private final SpeechPolicy policy;

    public SpeechRpc(SpeechLookup lookup, SpeechPolicy policy) { this.lookup = lookup; this.policy = policy; }

    @Override public void getOrCreateSpeech(SpeechRequest request, StreamObserver<SpeechResponse> response) {
        try {
            var spec = policy.specification(request.getText());
            policy.validateWait(request.getWaitMillis());
            var result = lookup.getOrCreate(spec, request.getWaitMillis());
            response.onNext(SpeechResponse.newBuilder().setContentHash(spec.contentHash())
                    .setStatus(SpeechStatus.valueOf(result.status())).setAudioUrl(result.audioUrl()).build());
            response.onCompleted();
        } catch (IllegalArgumentException invalid) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("Invalid speech request").asRuntimeException());
        } catch (RuntimeException unavailable) {
            response.onError(Status.UNAVAILABLE.withDescription("Speech dependencies unavailable").asRuntimeException());
        }
    }

    public static ServerInterceptor authentication(InternalSecurity security) {
        return new ServerInterceptor() {
            @Override public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                    Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                try {
                    security.requireCaller(singleHeader(headers, "x-gateway-secret"), singleHeader(headers, "x-account-manager-id"));
                    return next.startCall(call, headers);
                } catch (InternalSecurity.Rejected rejected) {
                    call.close(rejected.authenticated() ? Status.PERMISSION_DENIED : Status.UNAUTHENTICATED, new Metadata());
                    return new ServerCall.Listener<>() {};
                }
            }
        };
    }
    private static String singleHeader(Metadata headers, String name) {
        var values = headers.getAll(Metadata.Key.of(name, Metadata.ASCII_STRING_MARSHALLER));
        if (values == null) return null;
        var iterator = values.iterator();
        String value = iterator.next();
        if (iterator.hasNext()) {
            if (name.equals("x-account-manager-id")) return null;
            throw new InternalSecurity.Rejected(false);
        }
        return value;
    }

}
