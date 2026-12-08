package dk.ek.gruppe2.storypath;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

/** Simulates CharacterManager's owner-scoped lookup for the GraphQL test fixtures. */
final class CharacterOwnershipFixture {
    static void configure(CharacterOwnership ownership, JdbcClient db) {
        doAnswer(call -> {
            String id = call.getArgument(0);
            Jwt jwt = call.getArgument(1);
            boolean owner = db.sql("SELECT 1 FROM character_owner WHERE character_id=:id AND issuer=:issuer AND subject=:subject")
                    .param("id", id).param("issuer", jwt.getClaimAsString("iss"))
                    .param("subject", jwt.getSubject()).query(Integer.class).optional().isPresent();
            if (!owner) throw new AccessDeniedException("Access to character history denied");
            return null;
        }).when(ownership).requireOwner(anyString(), any(Jwt.class));
    }
}
