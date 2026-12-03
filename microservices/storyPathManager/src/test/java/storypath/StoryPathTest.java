package storypath;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Date;
import org.junit.jupiter.api.*;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"AMQP_URL=amqp://guest:guest@localhost/", "spring.rabbitmq.listener.simple.auto-startup=false"})
@AutoConfigureMockMvc
class StoryPathTest {
    static final RSAKey signingKey;
    static final HttpServer jwks;
    static final String issuer;
    static final Path db;
    static {
        try {
            db = Files.createTempDirectory("story-test").resolve("history.db");
            signingKey = new RSAKeyGenerator(2048).keyID("test").generate();
            jwks = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            issuer = "http://127.0.0.1:" + jwks.getAddress().getPort() + "/realms/test";
            jwks.createContext("/realms/test/protocol/openid-connect/certs", exchange -> {
                byte[] body = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,body.length);
                try (var stream = exchange.getResponseBody()) { stream.write(body); }
            });
            jwks.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry props) {
        props.add("KEYCLOAK_ISSUER", () -> issuer);
        props.add("HISTORY_DB", db::toString);
    }
    @AfterAll static void close() { jwks.stop(0); }
    @Autowired MockMvc api;
    @Autowired Messaging worker;
    @Autowired History history;

    String token(String sub,String aud) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(issuer).subject(sub).audience(aud).claim("typ","Bearer")
                .expirationTime(new Date(System.currentTimeMillis()+60000)).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(),claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    @Test void consumesOnceAndFiltersBySignedOwner() throws Exception {
        String event = """
            {"eventId":"0f9c2d1e-7a41-4f0c-9d8e-3b2a1c5e6f70","eventType":"player-choice.made",
             "occurredAt":"2026-11-17T13:42:01.284Z","schemaVersion":1,"payload":{"characterId":"char-123",
             "sceneId":42,"sceneVersion":7,"choiceId":"00118","choiceLabel":"Trust him","beat":"Trust","destinationSceneId":58}}
            """;
        var message = new Message(event.getBytes(StandardCharsets.UTF_8));
        worker.accept(message);
        worker.accept(message);
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> worker.accept(
                new Message(event.replace("Trust him","Leave").getBytes(StandardCharsets.UTF_8))));
        assertTrue(history.choices(issuer,"alice",50,0).isEmpty());
        history.bind("char-123",issuer,"alice");
        assertThrows(IllegalArgumentException.class, () -> history.bind("char-123",issuer,"bob"));

        var query = "{\"query\":\"{ myStoryPath { choiceId sceneId sceneVersion } }\"}";
        api.perform(post("/graphql").contentType("application/json").content(query)).andExpect(status().isUnauthorized());
        api.perform(post("/graphql").contentType("application/json").content(query)
                .header("Authorization","Bearer "+token("alice","other"))).andExpect(status().isUnauthorized());
        api.perform(post("/graphql").contentType("application/json").content(query)
                .header("Authorization","Bearer "+token("bob","storypathmanager")))
                .andExpect(jsonPath("$.data.myStoryPath").isEmpty());
        api.perform(post("/graphql").contentType("application/json").content(query)
                .header("Authorization","Bearer "+token("alice","storypathmanager")))
                .andExpect(jsonPath("$.data.myStoryPath.length()").value(1))
                        .andExpect(jsonPath("$.data.myStoryPath[0].choiceId").value("00118"))
                        .andExpect(jsonPath("$.data.myStoryPath[0].sceneVersion").value(7));
    }
}
