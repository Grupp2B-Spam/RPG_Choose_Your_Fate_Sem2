package dk.ek.gruppe2.ttsmanager.config;

import com.linecorp.armeria.server.graphql.GraphqlService;
import dk.ek.gruppe2.ttsmanager.controller.SpeechGraphQlController;
import dk.ek.gruppe2.ttsmanager.controller.SpeechMutationResolver;
import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;
import graphql.GraphQL;
import graphql.GraphqlErrorBuilder;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.DataFetcherExceptionHandlerResult;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

@Configuration(proxyBeanMethods = false)
public class SpeechGraphQlConfiguration {
    private static final Logger log = LoggerFactory.getLogger(SpeechGraphQlConfiguration.class);

    @Bean
    SpeechMutationResolver speechMutationResolver(SpeechLookup lookup, SpeechPolicy policy) {
        return new SpeechMutationResolver(lookup, policy);
    }

    @Bean
    public GraphqlService speechGraphQlService(SpeechMutationResolver resolver) {
        var wiring = RuntimeWiring.newRuntimeWiring()
                .type("Query", type -> type.dataFetcher("serviceName", environment -> "TextToSpeechManager"))
                .type("Mutation", type -> type.dataFetcher("getOrCreateSpeech", environment ->
                        resolver.getOrCreateSpeech(environment.getArgument("text"), environment.getArgument("waitMillis"))))
                .build();
        GraphQL graphql;
        try (var source = new InputStreamReader(new ClassPathResource("graphql/speech.graphqls").getInputStream(),
                StandardCharsets.UTF_8)) {
            var schema = new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(source), wiring);
            graphql = GraphQL.newGraphQL(schema)
                    .defaultDataFetcherExceptionHandler(this::handleResolverFailure)
                    .build();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read speech GraphQL schema", failure);
        }

        return GraphqlService.builder().graphql(graphql)
                // JDBC, broker confirmations and bounded polling must not run on the I/O event loop.
                .useBlockingTaskExecutor(true)
                .enableWebSocket(false)
                .build();
    }

    @Bean
    SpeechGraphQlController speechGraphQlController(GraphqlService service, InternalSecurity security) {
        return new SpeechGraphQlController(service, security);
    }

    private CompletableFuture<DataFetcherExceptionHandlerResult> handleResolverFailure(
            DataFetcherExceptionHandlerParameters parameters) {
        boolean invalidInput = parameters.getException() instanceof IllegalArgumentException;
        if (!invalidInput) {
            // Do not log request text, bearer credentials or provider exception messages.
            log.warn("Speech GraphQL dependency failed at {} ({})", parameters.getPath(),
                    parameters.getException().getClass().getSimpleName());
        }
        var error = GraphqlErrorBuilder.newError()
                .path(parameters.getPath())
                .location(parameters.getSourceLocation())
                .message(invalidInput ? "Invalid speech request" : "Speech dependencies unavailable")
                .extensions(Map.of("code", invalidInput ? "BAD_USER_INPUT" : "UNAVAILABLE"))
                .build();
        return CompletableFuture.completedFuture(
                DataFetcherExceptionHandlerResult.newResult().error(error).build());
    }
}
