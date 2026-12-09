package dk.ek.gruppe2.storypath;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

class CharacterOwnershipTest {
    @Test void forwardsVerifiedTokenAndFailsClosed() throws Exception {
        var status = new AtomicInteger(200);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/choose-your-fate/characters/7", request -> {
            boolean correct = "Bearer verified-token".equals(request.getRequestHeaders().getFirst("Authorization"))
                    && "1".equals(request.getRequestHeaders().getFirst("X-API-VERSION"));
            request.sendResponseHeaders(correct ? status.get() : 400, -1);
            request.close();
        });
        server.start();
        try {
            var client = new CharacterOwnership("http://127.0.0.1:" + server.getAddress().getPort());
            var jwt = Jwt.withTokenValue("verified-token").header("alg", "none").subject("owner").build();
            assertDoesNotThrow(() -> client.requireOwner("7", jwt));
            status.set(404);
            assertThrows(AccessDeniedException.class, () -> client.requireOwner("7", jwt));
            status.set(503);
            assertThrows(IllegalStateException.class, () -> client.requireOwner("7", jwt));
            assertThrows(AccessDeniedException.class, () -> client.requireOwner("../7", jwt));
        } finally { server.stop(0); }
    }
}
