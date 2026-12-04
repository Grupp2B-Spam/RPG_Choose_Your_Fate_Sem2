package dk.ek.gruppe2.storycontent;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dk.ek.gruppe2.storycontent.api.SceneController;
import dk.ek.gruppe2.storycontent.config.ApiVersionConfig;
import dk.ek.gruppe2.storycontent.config.SecurityConfig;
import dk.ek.gruppe2.storycontent.service.SceneService;

/**
 * Who may reach the authoring API.
 *
 * <p>A slice test, so it needs neither Docker nor Keycloak: the {@code jwt()} post
 * processor builds an already-validated token with whatever authorities a case needs.
 * That is the right level for these assertions — the rules under test are ours, while
 * signature and issuer checking is Spring's and is covered by the end-to-end run against
 * a real Keycloak.
 *
 * <p>The negative cases are the valuable ones. A filter chain that lets everything
 * through still passes every happy path, so a test that only proves an admin can get in
 * proves almost nothing.
 */
@WebMvcTest(SceneController.class)
@Import(SecurityConfig.class)
@DisplayName("The authoring API requires an admin token")
class SecurityRulesTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SceneService scenes;

    @Test
    @DisplayName("no token at all is refused")
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(get("/admin/scenes").header(ApiVersionConfig.HEADER, "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a signed-in player without the admin role is refused")
    void aPlayerIsForbidden() throws Exception {
        // The distinction that matters: this caller is authenticated, and still must not
        // be able to rewrite the game's content.
        mvc.perform(get("/admin/scenes")
                        .header(ApiVersionConfig.HEADER, "1")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("an admin is served")
    void anAdminIsAllowed() throws Exception {
        org.mockito.BDDMockito.given(scenes.findAll()).willReturn(List.of());

        mvc.perform(get("/admin/scenes")
                        .header(ApiVersionConfig.HEADER, "1")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("writes are guarded too, not only reads")
    void writesRequireAdmin() throws Exception {
        String body = """
                {"chapterId": 1, "name": "Town Gate"}
                """;

        mvc.perform(post("/admin/scenes")
                        .header(ApiVersionConfig.HEADER, "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("the health probes are not blocked by the filter chain")
    void healthProbesAreNotBlocked() throws Exception {
        // Actuator is not part of this slice, so the request cannot reach a real health
        // endpoint — 404 is the expected outcome. What this proves is the narrow thing
        // it claims: the filter chain let it through rather than answering 401.
        //
        // That the probes actually respond is checked against a running service, which is
        // the only place it can be checked honestly. It matters because a chain that
        // requires a token everywhere turns readiness into a permanent 401, and the pod
        // then never joins the Service with no error that says so.
        int status = mvc.perform(get("/actuator/health/readiness"))
                .andReturn().getResponse().getStatus();

        org.assertj.core.api.Assertions.assertThat(status)
                .as("the health probes must not be behind authentication")
                .isNotIn(401, 403);
    }
}
