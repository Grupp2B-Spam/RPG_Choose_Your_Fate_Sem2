package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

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
    private final RestClient http;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;

    /** Renewed a little early: a token that expires in flight fails a step for no reason. */
    private static final Duration EARLY = Duration.ofSeconds(30);

    private volatile String token;
    private volatile Instant expiresAt = Instant.EPOCH;

    ServiceTokenSource(RestClient http, String issuerUri, String clientId, String clientSecret) {
        this.http = http;
        this.tokenUri = issuerUri.replaceAll("/+$", "") + "/protocol/openid-connect/token";
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    synchronized String bearer() {
        if (token != null && Instant.now().isBefore(expiresAt)) {
            return token;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);

        Map<?, ?> response;
        try {
            response = http.post().uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
        } catch (RuntimeException failure) {
            throw new IdentityAdmin.IdentityAdminException(
                    "Could not obtain a service token from " + tokenUri, failure);
        }
        if (response == null || !(response.get("access_token") instanceof String issued)) {
            throw new IdentityAdmin.IdentityAdminException("Token endpoint returned no access_token");
        }
        long lifetime = response.get("expires_in") instanceof Number seconds ? seconds.longValue() : 60L;
        token = issued;
        expiresAt = Instant.now().plusSeconds(lifetime).minus(EARLY);
        return token;
    }
}
