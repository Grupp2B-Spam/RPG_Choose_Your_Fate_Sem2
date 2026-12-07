package dk.ek.gruppe2.recapmanager.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Same issuer/backchannel distinction and role sources as StoryContentManager. */
@ConfigurationProperties("app.security")
public class KeycloakProperties {
    private String issuer = "";
    private String jwkSetUri = "";
    private String audience = "";
    private String roleSource = "realm";
    private String roleClientId = "";
    public String getIssuer() { return issuer; }
    public void setIssuer(String value) { issuer = value; }
    public String getJwkSetUri() { return jwkSetUri; }
    public void setJwkSetUri(String value) { jwkSetUri = value; }
    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }
    public String getRoleSource() { return roleSource; }
    public void setRoleSource(String value) { roleSource = value; }
    public String getRoleClientId() { return roleClientId; }
    public void setRoleClientId(String value) { roleClientId = value; }
    public String resolvedJwkSetUri() {
        return jwkSetUri.isBlank() ? issuer.replaceAll("/+$", "") + "/protocol/openid-connect/certs" : jwkSetUri;
    }
}
