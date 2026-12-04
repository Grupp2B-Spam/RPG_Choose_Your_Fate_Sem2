package dk.ek.gruppe2.ttsmanager.connection;
import dk.ek.gruppe2.ttsmanager.support.KeycloakTestTokens;
import dk.ek.gruppe2.ttsmanager.config.KeycloakConfiguration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;
import static org.assertj.core.api.Assertions.*;
class KeycloakValidationCT {
    @Test void publishedKeysValidateSignatureIssuerAudienceAndLifetime() {
        try (var keys = new KeycloakTestTokens(); var other = new KeycloakTestTokens()) {
            var decoder = keys.decoder();
            var valid = decoder.decode(keys.token("42", "USER"));
            assertThat(valid.getSubject()).isEqualTo("42");
            for (String invalid : java.util.List.of(other.token("42", "USER", keys.issuer(), "test-api", Instant.now().plusSeconds(60)),
                    keys.token("42", "USER", "https://wrong.test", "test-api", Instant.now().plusSeconds(60)),
                    keys.token("42", "USER", keys.issuer(), "other-api", Instant.now().plusSeconds(60)),
                    keys.token("42", "USER", keys.issuer(), null, Instant.now().plusSeconds(60)),
                    keys.token("42", "USER", keys.issuer(), "test-api", Instant.now().minusSeconds(120))))
                assertThatThrownBy(() -> decoder.decode(invalid)).isInstanceOf(JwtException.class);
            var converter = new KeycloakConfiguration().jwtAuthenticationConverter(keys.properties());
            assertThat(converter.convert(valid).getAuthorities()).extracting(org.springframework.security.core.GrantedAuthority::getAuthority).contains("ROLE_USER").doesNotContain("ROLE_ADMIN");
        }
    }
}
