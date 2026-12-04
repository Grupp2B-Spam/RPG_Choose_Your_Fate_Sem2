package dk.ek.gruppe2.storycontent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything about token validation that depends on how Keycloak is configured.
 *
 * <p>All of it is configuration rather than code, so a realm decision — renaming a role,
 * moving roles from the realm to a client, adding an audience — does not require touching
 * this service.
 */
@ConfigurationProperties("app.security")
public class SecurityProperties {

    /**
     * The issuer exactly as it appears in the token's {@code iss} claim.
     *
     * <p>Not necessarily a URL this service can reach. Keycloak writes whatever
     * {@code KC_HOSTNAME} says, so a token minted for a browser on
     * {@code http://localhost:8082} carries that string even when this service talks to
     * the container on {@code http://keycloak:8080}. Validation compares strings, so this
     * must match the token rather than match the network.
     */
    private String issuer = "";

    /**
     * Where to fetch the signing keys, when that differs from the issuer.
     *
     * <p>This is the half that has to be reachable. Inside Docker it is the container
     * address; from the IDE it is localhost. Left blank, it is derived from
     * {@link #issuer}, which is right whenever the two are the same host.
     */
    private String jwkSetUri = "";

    /**
     * Required value of the {@code aud} claim. Blank disables the check.
     *
     * <p>Keycloak does not put a meaningful audience in a token by itself — it needs an
     * audience mapper. Blank is therefore allowed, so this service still starts against a
     * realm that has not been configured yet, rather than failing in a way that looks
     * like a bug in the service.
     */
    private String audience = "";

    /** Where to read roles from: {@code realm}, {@code client} or {@code both}. */
    private String roleSource = "realm";

    /** The client whose roles to read, when {@link #roleSource} includes client roles. */
    private String roleClientId = "";

    /** The Keycloak role name that grants access to the authoring API. */
    private String adminRole = "ADMIN";

    /** Serve Swagger and the OpenAPI document without a token. */
    private boolean publicDocs = true;

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getJwkSetUri() {
        return jwkSetUri;
    }

    public void setJwkSetUri(String jwkSetUri) {
        this.jwkSetUri = jwkSetUri;
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }

    public String getRoleSource() {
        return roleSource;
    }

    public void setRoleSource(String roleSource) {
        this.roleSource = roleSource;
    }

    public String getRoleClientId() {
        return roleClientId;
    }

    public void setRoleClientId(String roleClientId) {
        this.roleClientId = roleClientId;
    }

    public String getAdminRole() {
        return adminRole;
    }

    public void setAdminRole(String adminRole) {
        this.adminRole = adminRole;
    }

    public boolean isPublicDocs() {
        return publicDocs;
    }

    public void setPublicDocs(boolean publicDocs) {
        this.publicDocs = publicDocs;
    }

    /** The keys endpoint to actually call: the override if set, otherwise derived. */
    public String resolvedJwkSetUri() {
        if (!jwkSetUri.isBlank()) {
            return jwkSetUri;
        }
        return issuer.replaceAll("/+$", "") + "/protocol/openid-connect/certs";
    }
}
