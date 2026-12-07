package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The credential the saga runs on.
 *
 * <p>Phase 1 could forward the signed-in user's access token, but phase 2 happens days
 * later with nobody signed in, and the recovery sweep happens with nobody there at all.
 * Two credential paths for the same three calls would mean the half nobody watches is the
 * half nobody tests, so both phases use the client credentials grant.
 *
 * <p>ADR-037 said the end-user token is the system's identity model and that a credential
 * minted for a user is the wrong one for work triggered by a queue or a timer. This is
 * that exception, and it is still a token the receiver validates rather than a shared
 * secret it has to take on trust.
 */
class ServiceTokenSource {
    /**
     * The scope that makes a token usable on Keycloak's admin API.
     *
     * <p>Since Keycloak 26.8 the admin API expects an audience of its own,
     * {@code <root>/admin/realms/<realm>}, which only this scope adds. Without it the
     * token is perfectly valid, carries {@code manage-users}, and is still refused with a
     * bare 401 — the roles are never looked at. The client must also have the scope
     * assigned, which the realm file does.
     */
    static final String ADMIN_API_SCOPE = "kc-admin-api";

    private final RestClient http;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;

    /** Renewed a little early: a token that expires in flight fails a step for no reason. */
    private static final Duration EARLY = Duration.ofSeconds(30);

    /**
     * One entry per scope.
     *
     * <p>The participants are deliberately not handed the admin-scoped token. They have no
     * use for it, and a token that can disable any user in the realm should not be lying
     * in three services' request logs because it was convenient to reuse.
     */
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    private record Token(String bearer, Instant expiresAt) {}

    ServiceTokenSource(RestClient http, String issuerUri, String clientId, String clientSecret) {
        this.http = http;
        this.tokenUri = issuerUri.replaceAll("/+$", "") + "/protocol/openid-connect/token";
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    /** The credential for the participants: no scope beyond the realm roles it carries. */
    String bearer() {
        return bearer("");
    }

    synchronized String bearer(String scope) {
        var held = tokens.get(scope);
        if (held != null && Instant.now().isBefore(held.expiresAt())) {
            return held.bearer();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        if (!scope.isEmpty()) {
            form.add("scope", scope);
        }

        Map<?, ?> response;
        try {
            response = Json.toMap(http.post().uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(String.class));
        } catch (RuntimeException failure) {
            throw new IdentityAdmin.IdentityAdminException(
                    "Could not obtain a service token from " + tokenUri, failure);
        }
        if (response == null || !(response.get("access_token") instanceof String issued)) {
            throw new IdentityAdmin.IdentityAdminException("Token endpoint returned no access_token");
        }
        long lifetime = response.get("expires_in") instanceof Number seconds ? seconds.longValue() : 60L;
        tokens.put(scope, new Token(issued, Instant.now().plusSeconds(lifetime).minus(EARLY)));
        return issued;
    }
}
