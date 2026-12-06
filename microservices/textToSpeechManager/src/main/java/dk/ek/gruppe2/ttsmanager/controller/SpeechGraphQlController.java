package dk.ek.gruppe2.ttsmanager.controller;

import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.server.ServiceRequestContext;
import com.linecorp.armeria.server.annotation.Blocking;
import com.linecorp.armeria.server.annotation.Post;
import com.linecorp.armeria.server.graphql.GraphqlService;
import dk.ek.gruppe2.ttsmanager.security.InternalSecurity;

/** Authenticates HTTP callers before delegating GraphQL transport to Armeria. */
public final class SpeechGraphQlController {
    private final GraphqlService service;
    private final InternalSecurity security;

    public SpeechGraphQlController(GraphqlService service, InternalSecurity security) {
        this.service = service;
        this.security = security;
    }

    @Post("/graphql")
    @Blocking
    public HttpResponse receive(ServiceRequestContext context, HttpRequest request) throws Exception {
        try {
            var credentials = request.headers().getAll("x-gateway-secret");
            if (credentials.size() != 1) {
                throw new InternalSecurity.Rejected(false);
            }
            var accounts = request.headers().getAll("x-account-manager-id");
            if (accounts.size() != 1) {
                throw new InternalSecurity.Rejected(true);
            }
            security.requireCaller(credentials.getFirst(), accounts.getFirst());
        } catch (InternalSecurity.Rejected rejected) {
            return HttpResponse.of(rejected.authenticated() ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED);
        }

        // Preserve the public JSON-only POST contract. Parsing, operation selection,
        // validation, content negotiation and response serialization belong to Armeria.
        var contentType = request.contentType();
        if (contentType == null || !contentType.is(MediaType.JSON)) {
            return HttpResponse.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        return service.serve(context, request);
    }
}
