package dk.ek.gruppe2.ttsmanager.controller;

import com.linecorp.armeria.common.*;
import com.linecorp.armeria.server.annotation.*;
import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;
import graphql.ExecutionInput;
import graphql.GraphQL;
import graphql.GraphqlErrorBuilder;
import graphql.execution.DataFetcherExceptionHandlerResult;
import graphql.schema.idl.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;

/** GraphQL transport only; cache, queueing and bounded waiting stay in SpeechLookup. */
public final class SpeechGraphQlController {
    private final InternalSecurity security;
    private final ObjectMapper json;
    private final GraphQL graphql;

    public SpeechGraphQlController(SpeechLookup lookup, SpeechPolicy policy, InternalSecurity security, ObjectMapper json) {
        this.security = security; this.json = json;
        String schema;
        try (var source = getClass().getResourceAsStream("/graphql/speech.graphqls")) {
            if (source == null) throw new IllegalStateException("Speech GraphQL schema is missing");
            schema = new String(source.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) { throw new IllegalStateException("Cannot read speech schema", failure); }
        var wiring = RuntimeWiring.newRuntimeWiring()
                .type("Query", type -> type.dataFetcher("serviceName", env -> "TextToSpeechManager"))
                .type("Mutation", type -> type.dataFetcher("getOrCreateSpeech", env -> {
                    String text = env.getArgument("text");
                    int waitMillis = env.getArgument("waitMillis");
                    var spec = policy.specification(text);
                    policy.validateWait(waitMillis);
                    var result = lookup.getOrCreate(spec, waitMillis);
                    return Map.of("contentHash", spec.contentHash(), "status", result.status(), "audioUrl", result.audioUrl());
                })).build();
        graphql = GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(schema), wiring))
                .defaultDataFetcherExceptionHandler(parameters -> {
                    boolean invalid = parameters.getException() instanceof IllegalArgumentException;
                    var error = GraphqlErrorBuilder.newError(parameters.getDataFetchingEnvironment())
                            .message(invalid ? "Invalid speech request" : "Speech dependencies unavailable")
                            .extensions(Map.of("code", invalid ? "BAD_USER_INPUT" : "UNAVAILABLE")).build();
                    return CompletableFuture.completedFuture(DataFetcherExceptionHandlerResult.newResult().error(error).build());
                }).build();
    }

    @Post("/graphql") @Blocking
    public HttpResponse receive(AggregatedHttpRequest request) {
        try {
            var secrets = request.headers().getAll("x-gateway-secret");
            if (secrets.size() != 1) throw new InternalSecurity.Rejected(false);
            var accounts = request.headers().getAll("x-account-manager-id");
            security.requireCaller(secrets.getFirst(), accounts.size() == 1 ? accounts.getFirst() : null);
            if (!request.headers().get("content-type", "").split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
                return HttpResponse.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            var body = json.readTree(request.contentUtf8());
            if (body == null || !body.isObject() || !body.path("query").isString()
                    || (body.hasNonNull("variables") && !body.path("variables").isObject())
                    || (body.hasNonNull("operationName") && !body.path("operationName").isString()))
                return HttpResponse.of(HttpStatus.BAD_REQUEST);
            var input = ExecutionInput.newExecutionInput().query(body.path("query").asString());
            if (body.hasNonNull("operationName")) input.operationName(body.path("operationName").asString());
            if (body.hasNonNull("variables")) input.variables(json.convertValue(body.path("variables"), new TypeReference<Map<String, Object>>() {}));
            var result = graphql.execute(input.build());
            // GraphQL errors may accompany HTTP 200; consumers must inspect the envelope.
            return HttpResponse.of(HttpStatus.OK, MediaType.JSON_UTF_8, json.writeValueAsString(result.toSpecification()));
        } catch (InternalSecurity.Rejected rejected) {
            return HttpResponse.of(rejected.authenticated() ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED);
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) {
            return HttpResponse.of(HttpStatus.BAD_REQUEST);
        }
    }
}
