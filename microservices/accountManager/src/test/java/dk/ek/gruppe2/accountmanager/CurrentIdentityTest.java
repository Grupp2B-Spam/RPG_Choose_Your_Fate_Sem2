package dk.ek.gruppe2.accountmanager;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Locale;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.oidc.client-secret=test-client-secret",
        "app.gateway.secret=test-gateway-secret",
        "spring.datasource.url=${ACCOUNT_TEST_DB_URL:jdbc:h2:mem:account-test;MODE=MySQL;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${ACCOUNT_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${ACCOUNT_TEST_DB_PASSWORD:}"
})
@AutoConfigureMockMvc
class CurrentIdentityTest {
    private static final String ISSUER = "http://localhost:8082/realms/choose-your-fate";
    private static final String PROFILE = "/api/accounts/me";
    private static final String GATEWAY_SESSION = "/api/accounts/gateway-session";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void startsKeycloakLoginWithPkceAndKeepsTheClientSecretOnTheServer() throws Exception {
        var response = mvc.perform(get("/oauth2/authorization/keycloak"))
                .andExpect(status().isFound()).andReturn().getResponse();

        String destination = response.getRedirectedUrl();
        assertThat(destination).startsWith(ISSUER + "/protocol/openid-connect/auth?");
        assertThat(destination).doesNotContain("test-client-secret");
        var params = UriComponentsBuilder.fromUriString(destination).build().getQueryParams();
        assertThat(params.getFirst("client_id")).isEqualTo("account-manager");
        assertThat(params.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(params.getFirst("state")).isNotBlank();
        assertThat(params.getFirst("nonce")).isNotBlank();
        assertThat(java.net.URLDecoder.decode(params.getFirst("scope"), UTF_8).split(" ")).contains("openid", "profile", "email");
    }

    @Test
    void requiresASessionAndProtectsProfileWritesAndLogoutWithCsrf() throws Exception {
        mvc.perform(get(PROFILE)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/accounts/csrf")).andExpect(status().isUnauthorized());
        mvc.perform(get(PROFILE).header("Authorization", "Bearer not-a-session"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(PROFILE).with(player("player"))
                        .contentType("application/json").content("{\"displayName\":\"Scout\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/auth/keycloak/logout").with(player("player")))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/accounts/csrf").with(player("player")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void logoutRedirectsWithoutPuttingATokenInTheBrowserUrl() throws Exception {
        var response = mvc.perform(post("/auth/keycloak/logout").with(player("player")).with(csrf()))
                .andExpect(status().isFound()).andReturn().getResponse();

        assertThat(response.getRedirectedUrl())
                .startsWith(ISSUER + "/protocol/openid-connect/logout?")
                .contains("client_id=account-manager", "post_logout_redirect_uri=")
                .doesNotContain("id_token_hint", "access_token");
    }

    @Test
    void savesAndReadsOnlyTheAuthenticatedPlayersProfile() throws Exception {
        String subject = "player-" + UUID.randomUUID();
        mvc.perform(get(PROFILE).with(player(subject)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.email").value("test-player@example.com"))
                .andExpect(jsonPath("$.profile").isEmpty());

        String result = mvc.perform(put(PROFILE).with(player(subject)).with(csrf())
                        .contentType("application/json").content("{\"displayName\":\"  River Walker  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.displayName").value("River Walker"))
                .andReturn().getResponse().getContentAsString();
        String accountId = JsonPath.read(result, "$.profile.accountId");

        mvc.perform(put(PROFILE).with(player(subject)).with(csrf())
                        .contentType("application/json").content("{\"displayName\":\"River Scout\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.accountId").value(accountId));
        mvc.perform(get(PROFILE).with(player(subject)))
                .andExpect(jsonPath("$.profile.displayName").value("River Scout"));
        mvc.perform(get(PROFILE).with(player(subject.toUpperCase(Locale.ROOT))))
                .andExpect(jsonPath("$.profile").isEmpty());
    }

    @Test
    void preservesTrustedLegacyLinksAndRejectsClientSuppliedLinks() throws Exception {
        String subject = UUID.randomUUID().toString();
        int existingId = 4032;
        jdbc.sql("""
                INSERT INTO account_profile (oidc_issuer, oidc_subject, display_name, legacy_account_id)
                VALUES (:issuer, :subject, 'Existing player', :legacyId)
                """)
                .param("issuer", ISSUER.getBytes(UTF_8))
                .param("subject", subject.getBytes(UTF_8))
                .param("legacyId", existingId)
                .update();
        try {
            mvc.perform(put(PROFILE).with(player(subject)).with(csrf())
                            .contentType("application/json").content("{\"displayName\":\"  \"}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(put(PROFILE).with(player(subject)).with(csrf())
                            .contentType("application/json").content("{\"displayName\":\"Name\",\"legacyAccountId\":999}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(put(PROFILE).with(player(subject)).with(csrf())
                            .contentType("application/json").content("{\"displayName\":\"Player renamed\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profile.legacyAccountId").value(existingId));
        } finally {
            jdbc.sql("DELETE FROM account_profile WHERE oidc_issuer = :issuer AND oidc_subject = :subject")
                    .param("issuer", ISSUER.getBytes(UTF_8))
                    .param("subject", subject.getBytes(UTF_8))
                    .update();
        }
    }

    @Test
    void gatewayNeedsItsOwnCredentialAndAKeycloakSessionButNoOptionalProfile() throws Exception {
        String subject = "gateway-player-" + UUID.randomUUID();
        mvc.perform(get(GATEWAY_SESSION).header("X-Gateway-Secret", "test-gateway-secret"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(GATEWAY_SESSION).with(player(subject)))
                .andExpect(status().isForbidden());
        mvc.perform(get(PROFILE).with(player(subject)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.profile").isEmpty());

        mvc.perform(get(GATEWAY_SESSION).with(player(subject)).header("X-Gateway-Secret", "incorrect"))
                .andExpect(status().isForbidden());
        mvc.perform(get(GATEWAY_SESSION).with(player(subject))
                        .header("X-Gateway-Secret", "test-gateway-secret"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                // The gateway turns this into Authorization: Bearer on the way in. Without
                // it the services receive no credential and refuse every request.
                .andExpect(header().exists("X-Access-Token"))
                .andExpect(header().string("X-Access-Token", org.hamcrest.Matchers.not(org.hamcrest.Matchers.emptyString())))
                // The token is the only thing that crosses. An identity header would be an
                // assertion the receiving service cannot check, so its absence is the point
                // rather than an omission, and is asserted here to keep it that way.
                .andExpect(header().doesNotExist("X-Account-Manager-Id"));
    }

    /**
     * The registration id has to be the one the application uses, because the gateway
     * session check resolves the authorized client by that name to read the access token
     * out of the session. The default id the test support supplies would not be found.
     */
    private static final ClientRegistration KEYCLOAK = ClientRegistration
            .withRegistrationId("keycloak")
            .clientId("account-manager")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("{baseUrl}/login/oauth2/code/keycloak")
            .authorizationUri(ISSUER + "/protocol/openid-connect/auth")
            .tokenUri(ISSUER + "/protocol/openid-connect/token")
            .build();

    private static RequestPostProcessor player(String subject) {
        return oidcLogin().clientRegistration(KEYCLOAK)
                .idToken(token -> token.issuer(ISSUER).subject(subject)
                .claim("email", "test-player@example.com")
                .claim("preferred_username", "test-player").audience(java.util.List.of("account-manager")));
    }
}
