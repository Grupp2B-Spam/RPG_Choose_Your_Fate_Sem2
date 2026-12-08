package dk.ek.gruppe2.recapmanager.unit;

import dk.ek.gruppe2.recapmanager.security.*;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;


import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CharacterAuthorizationServiceTest {
    private final CharacterAccessChecker ownership = mock(CharacterAccessChecker.class);
    private final dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository records =
            mock(dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository.class);
    private final dk.ek.gruppe2.recapmanager.deletion.RecapDeletionRepository deletions =
            mock(dk.ek.gruppe2.recapmanager.deletion.RecapDeletionRepository.class);
    private final CharacterAuthorizationService service = new CharacterAuthorizationService(ownership, records, deletions);


    @AfterEach void clearCaller() { SecurityContextHolder.clearContext(); }

    @Test void ownerMayRequestTheirCharacter() {
        authenticate("42", "ROLE_USER");
        when(ownership.canAccess(1, "42")).thenReturn(true);
        assertThatCode(() -> service.requireAccessToCharacter(1)).doesNotThrowAnyException();
    }

    @Test void anotherPlayersCharacterIsDenied() {
        authenticate("43", "ROLE_USER");
        assertThatThrownBy(() -> service.requireAccessToCharacter(1)).isInstanceOf(AccessDeniedException.class);
        verify(ownership).canAccess(1, "43");
    }

    @Test void anUnverifiedSpringIdentityCannotReadRecaps() {
        SecurityContextHolder.getContext().setAuthentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("42", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        assertThatThrownBy(() -> service.requireAccessToCharacter(1)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(ownership);
    }

    @Test void storyPathAssociationUsesTheOwnerSubjectRatherThanTheCharacterOrServiceSubject() {
        authenticate("42", "ROLE_USER");
        service.acceptStoryPathOwnership(1, "42");
        var saved = org.mockito.ArgumentCaptor.forClass(dk.ek.gruppe2.recapmanager.model.CharacterOwnership.class);
        verify(records).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getCharacterId()).isEqualTo(1);
        assertThat(saved.getValue().getOwnerSubject()).isEqualTo("42");
    }

    @Test void foreignStoryPathOwnerCannotAssignOwnershipEvenWhenCharacterAndAccountNumbersMatch() {
        authenticate("42", "ROLE_USER");
        assertThatThrownBy(() -> service.acceptStoryPathOwnership(1, "1")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(records);
    }

    @Test void keycloakSubjectIsUsedDirectlyAndAdminHasNoOwnershipBypass() {
        authenticate("8c91237f-a039-40cf-8233-4488542f0ae7", "ROLE_ADMIN");
        service.acceptStoryPathOwnership(1, "8c91237f-a039-40cf-8233-4488542f0ae7");
        assertThatThrownBy(() -> service.acceptStoryPathOwnership(1, "another-subject")).isInstanceOf(AccessDeniedException.class);
    }

    private void authenticate(String subject, String role) {
        SecurityContextHolder.getContext().setAuthentication(dk.ek.gruppe2.recapmanager.support.KeycloakTestTokens.authentication(subject, role));
    }
}
