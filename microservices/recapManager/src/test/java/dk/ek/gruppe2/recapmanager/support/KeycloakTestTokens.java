package dk.ek.gruppe2.recapmanager.support;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import dk.ek.gruppe2.recapmanager.config.*;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Test-only signing authority; private keys are generated in memory and never used by runtime profiles. */
public final class KeycloakTestTokens implements AutoCloseable {
    private final RSAKey key;
    private final HttpServer server;
    public KeycloakTestTokens() {
        try {
            key = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/certs", exchange -> {
                byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close();
            }); server.start();
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    public String issuer() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/test"; }
    public String jwks() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/certs"; }
    public String token(String account, String role) { return token(account, role, issuer(), "test-api", Instant.now().plusSeconds(600)); }
    public String token(String account, String role, String issuer, String audience, Instant expires) {
        try {
            var claims = new JWTClaimsSet.Builder().subject(account).issuer(issuer).audience(audience)
                    .issueTime(Date.from(Instant.now().minusSeconds(10))).expirationTime(Date.from(expires))
                    .claim("realm_access", Map.of("roles", List.of(role))).build();
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key)); return jwt.serialize();
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    public KeycloakProperties properties() {
        var properties = new KeycloakProperties(); properties.setIssuer(issuer()); properties.setJwkSetUri(jwks());
        properties.setAudience("test-api"); return properties;
    }
    public JwtDecoder decoder() { return new KeycloakConfiguration().jwtDecoder(properties()); }
    public static JwtAuthenticationToken authentication(String account, String role) {
        var jwt = Jwt.withTokenValue("verified-test-token-" + account).header("alg", "RS256").subject(account)
                .claim("realm_access", Map.of("roles", List.of(role.replace("ROLE_", "")))).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(role.startsWith("ROLE_") ? role : "ROLE_" + role)));
    }
    @Override public void close() { server.stop(0); }
}
