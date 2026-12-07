package dk.ek.gruppe2.accountmanager.deletion;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The HTTP surface, and one claim in particular.
 *
 * <p>Cancellation has to work with no session, because phase 1 disables the Keycloak user
 * and the person entitled to cancel is therefore the one person who cannot sign in. That
 * is easy to write and easy to get wrong — a security configuration that quietly requires
 * authentication here would leave a feature that only ever worked in a unit test.
 */
@SpringBootTest(properties = {
        "app.oidc.client-secret=test-client-secret",
        "app.gateway.secret=test-gateway-secret",
        "spring.datasource.url=jdbc:h2:mem:deletion-endpoints-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.deletion.clients=stub",
        "app.deletion.scheduler.enabled=false",
        "spring.main.allow-bean-definition-overriding=true"
})
@AutoConfigureMockMvc
@Import(SagaTestSupport.class)
class DeletionEndpointsTest {
    private static final String ISSUER = "http://localhost:8082/realms/choose-your-fate";
    private static final String SUBJECT = "99999999-8888-7777-6666-555555555555";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void reset() {
        ((SagaTestSupport.StubIdentityAdmin) context.getBean("identityAdmin")).reset();
        List.of("characterManagerStub", "storyPathManagerStub", "recapManagerStub").forEach(bean -> {
            var stub = (SagaTestSupport.StubParticipant) context.getBean(bean);
            stub.reset();
            stub.seed(201);
        });
        jdbc.sql("DELETE FROM account_deletion_character").update();
        jdbc.sql("DELETE FROM account_deletion_step").update();
        jdbc.sql("DELETE FROM account_deletion_receipt").update();
        jdbc.sql("DELETE FROM account_deletion").update();
        jdbc.sql("DELETE FROM account_profile").update();
    }

    @Test
    void requestingDeletionAnswersWithTheTokenAndTheDateTheDataGoes() throws Exception {
        String body = requestDeletion();

        assertThat(JsonPath.<String>read(body, "$.sagaId")).isNotBlank();
        assertThat(JsonPath.<String>read(body, "$.cancellationToken")).isNotBlank();
        assertThat(JsonPath.<String>read(body, "$.purgeDueAt")).isNotBlank();
    }

    @Test
    void cancellingNeedsNoSessionAndNoCsrfToken() throws Exception {
        String body = requestDeletion();
        String sagaId = JsonPath.read(body, "$.sagaId");
        String token = JsonPath.read(body, "$.cancellationToken");

        // No oidcLogin(), no csrf(): exactly what a user holding only the token can send.
        mvc.perform(post("/api/accounts/deletion/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sagaId\":\"" + sagaId + "\",\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        var keycloak = (SagaTestSupport.StubIdentityAdmin) context.getBean("identityAdmin");
        assertThat(keycloak.isDisabled(SUBJECT)).isFalse();
    }

    @Test
    void aCancelWithTheWrongTokenIsNotFound() throws Exception {
        String sagaId = JsonPath.read(requestDeletion(), "$.sagaId");

        mvc.perform(post("/api/accounts/deletion/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sagaId\":\"" + sagaId + "\",\"token\":\"guessed\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aSecondRequestWhileOneIsRunningIsAConflict() throws Exception {
        requestDeletion();

        mvc.perform(post("/api/accounts/me/deletion").with(player()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.state").value("MARKED"));
    }

    @Test
    void theReceiptNeedsTheGatewaySecretAndCarriesNoIdentity() throws Exception {
        String sagaId = JsonPath.read(requestDeletion(), "$.sagaId");
        var clock = (SagaTestSupport.MutableClock) context.getBean("deletionClock");
        clock.advance(java.time.Duration.ofDays(31));
        context.getBean(DeletionOrchestrator.class).purgeDue();

        mvc.perform(get("/api/accounts/deletion/" + sagaId + "/receipt"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/accounts/deletion/" + sagaId + "/receipt")
                        .header("X-Gateway-Secret", "test-gateway-secret"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").isNumber())
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                // Nothing in the receipt identifies a person.
                .andExpect(jsonPath("$.ownerSubject").doesNotExist())
                .andExpect(jsonPath("$.issuer").doesNotExist());
    }

    @Test
    void anAnonymousDeletionRequestIsRefused() throws Exception {
        mvc.perform(post("/api/accounts/me/deletion").with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    private String requestDeletion() throws Exception {
        return mvc.perform(post("/api/accounts/me/deletion").with(player()).with(csrf()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
    }

    private static RequestPostProcessor player() {
        return oidcLogin().idToken(token -> token.issuer(ISSUER).subject(SUBJECT).claim("iss", ISSUER));
    }
}
