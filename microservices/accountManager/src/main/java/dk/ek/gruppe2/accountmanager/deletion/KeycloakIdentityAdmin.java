package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

/**
 * Disable, re-enable and finally remove the Keycloak user over the admin API.
 *
 * <p>The Keycloak subject is the user's id there, which is why no lookup is needed: the
 * same string the saga carries addresses the identity directly. That falls out of ADR-037
 * choosing the token's subject as the system's one identity.
 */
class KeycloakIdentityAdmin implements IdentityAdmin {
    private final RestClient http;
    private final ServiceTokenSource tokens;
    private final String usersUri;

    /**
     * @param issuerUri the realm issuer, {@code <root>/realms/<realm>}; the admin API sits
     *                  beside it at {@code <root>/admin/realms/<realm>}.
     */
    KeycloakIdentityAdmin(RestClient http, ServiceTokenSource tokens, String issuerUri) {
        this.http = http;
        this.tokens = tokens;
        String trimmed = issuerUri.replaceAll("/+$", "");
        int realms = trimmed.lastIndexOf("/realms/");
        if (realms < 0) {
            throw new IllegalArgumentException("Expected an issuer of the form <root>/realms/<realm>: " + issuerUri);
        }
        this.usersUri = trimmed.substring(0, realms) + "/admin/realms/"
                + trimmed.substring(realms + "/realms/".length()) + "/users/";
    }

    @Override
    public void disable(String subject) {
        setEnabled(subject, false);
    }

    @Override
    public void enable(String subject) {
        setEnabled(subject, true);
    }

    private void setEnabled(String subject, boolean enabled) {
        try {
            http.put().uri(usersUri + subject)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.bearer(ServiceTokenSource.ADMIN_API_SCOPE))
                    .body(Map.of("enabled", enabled))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException refused) {
            if (refused.getStatusCode() == HttpStatus.NOT_FOUND && enabled) {
                // Re-enabling a user that is already gone is not a compensation failure.
                return;
            }
            throw new IdentityAdminException("Keycloak refused to set enabled=" + enabled
                    + " on " + subject + ": " + refused.getStatusCode(), refused);
        } catch (RuntimeException unreachable) {
            throw new IdentityAdminException("Keycloak could not be reached to set enabled=" + enabled, unreachable);
        }
    }

    @Override
    public void delete(String subject) {
        try {
            http.delete().uri(usersUri + subject)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.bearer(ServiceTokenSource.ADMIN_API_SCOPE))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException refused) {
            if (refused.getStatusCode() == HttpStatus.NOT_FOUND) {
                // Already deleted. Phase 2 retries, so this is the expected second attempt.
                return;
            }
            throw new IdentityAdminException("Keycloak refused to delete " + subject + ": "
                    + refused.getStatusCode(), refused);
        } catch (RuntimeException unreachable) {
            throw new IdentityAdminException("Keycloak could not be reached to delete the user", unreachable);
        }
    }
}
