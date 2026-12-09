package dk.ek.gruppe2.accountmanager;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Actual OAuth callback and session handling; only the identity provider runs locally in the test. */
@SpringBootTest(properties = {
        "app.oidc.web-origin=http://localhost:5173", "app.oidc.client-secret=test-secret",
        "app.gateway.secret=test-gateway-secret",
        "spring.datasource.url=jdbc:h2:mem:account-login;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="
})
@AutoConfigureMockMvc
class KeycloakLoginFlowTest {
    private static final String ISSUER = "https://keycloak.example/realms/test";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static HttpServer provider;
    private static RSAKey key;
    private static String nonce;
    @Autowired MockMvc mvc;

    @DynamicPropertySource
    static void identityProvider(DynamicPropertyRegistry registry) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("login-test-key").generate();
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/realms/test/protocol/openid-connect/certs", exchange -> {
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        provider.createContext("/realms/test/protocol/openid-connect/token", exchange -> {
            try {
                Instant now = Instant.now();
                var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject("keycloak-player-id")
                        .audience("account-manager").issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300)))
                        .claim("nonce", nonce).claim("email", "player@example.com")
                        .claim("email_verified", true).build();
                var idToken = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
                idToken.sign(new RSASSASigner(key));
                byte[] body = JSON.writeValueAsBytes(Map.of("access_token", "server-held-access-token", "token_type", "Bearer",
                        "expires_in", 300, "scope", "openid profile email", "id_token", idToken.serialize()));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            } catch (Exception failure) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
            }
        });
        provider.start();
        registry.add("app.oidc.issuer", () -> ISSUER);
        registry.add("app.oidc.backchannel-issuer", () -> "http://127.0.0.1:" + provider.getAddress().getPort() + "/realms/test");
    }

    @AfterAll static void stopProvider() { if (provider != null) provider.stop(0); }

    @Test
    void keycloakCallbackOpensCharactersWithTheSignedEmailAndNoDisplayNameSetup() throws Exception {
        var start = mvc.perform(get("/oauth2/authorization/keycloak"))
                .andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(start.getResponse().getRedirectedUrl()).build().getQueryParams();
        nonce = URLDecoder.decode(parameters.getFirst("nonce"), StandardCharsets.UTF_8);
        // Sessions live in account-vault now, not in this request. Spring Session
        // carries them in the SESSION cookie, so the mock request has no HttpSession
        // of its own to hand on. Chaining by cookie is what a browser does anyway.
        Cookie session = start.getResponse().getCookie("SESSION");
        var callback = mvc.perform(get("/login/oauth2/code/keycloak").cookie(session)
                        .param("state", URLDecoder.decode(parameters.getFirst("state"), StandardCharsets.UTF_8)).param("code", "one-time-code"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost:5173/account")).andReturn();
        // Logging in rotates the session id, so the callback hands back a new cookie.
        Cookie rotated = callback.getResponse().getCookie("SESSION");
        Cookie signedIn = rotated != null ? rotated : session;
        mvc.perform(get("/api/accounts/me").cookie(signedIn))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("player@example.com"))
                .andExpect(jsonPath("$.subject").value("keycloak-player-id"))
                .andExpect(jsonPath("$.profile").isEmpty());
        mvc.perform(get("/api/accounts/gateway-session").cookie(signedIn)
                        .header("X-Gateway-Secret", "test-gateway-secret"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("X-Access-Token", "server-held-access-token"));
    }
}
