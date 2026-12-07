package dk.ek.gruppe2.recapmanager.security;
import dk.ek.gruppe2.recapmanager.deletion.RecapDeletionRepository;
import dk.ek.gruppe2.recapmanager.model.CharacterOwnership;
import dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class CharacterAuthorizationService {
    private final CharacterAccessChecker checker;
    private final CharacterOwnershipRepository ownership;
    private final RecapDeletionRepository deletions;
    public CharacterAuthorizationService(CharacterAccessChecker checker,CharacterOwnershipRepository ownership,
            RecapDeletionRepository deletions) {
        this.checker=checker;this.ownership=ownership;this.deletions=deletions;
    }
    public void requireApplicationRole() {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken) || !authentication.isAuthenticated()
                || authentication.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_USER") || a.getAuthority().equals("ROLE_ADMIN")))
            throw new AccessDeniedException("A permitted account identity is required");
    }
    @Transactional
    public void acceptStoryPathOwnership(int characterId,String ownerSubject) {
        requireApplicationRole();
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (characterId<=0 || !GatewayIdentity.validOwnerSubject(ownerSubject)
                || !ownerSubject.equals(GatewayIdentity.subject(authentication)))
            throw new AccessDeniedException("StoryPath character does not belong to this account");
        // A flagged row is invisible to findById, so without this check the branch below
        // would take "no row" at face value and insert over a primary key that is still
        // there. The caller is told the character is not theirs, which is the same answer
        // every other read gives while a deletion is under way.
        if (deletions.pendingOwnershipRows(characterId)>0)
            throw new AccessDeniedException("Character does not belong to this account");
        var saved=ownership.findById(characterId).orElse(null);
        if (saved==null) ownership.saveAndFlush(new CharacterOwnership(characterId,ownerSubject));
        else if (!ownerSubject.equals(saved.getOwnerSubject())) { saved.update(ownerSubject);ownership.saveAndFlush(saved); }
    }
    public boolean canAccessCharacter(Integer characterId,Authentication authentication) {
        return characterId!=null && characterId>0 && authentication instanceof JwtAuthenticationToken
                && authentication.isAuthenticated()
                && checker.canAccess(characterId,GatewayIdentity.subject(authentication));
    }
    public void requireAccessToCharacter(Integer characterId) {
        requireApplicationRole();
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (characterId==null || characterId<=0 || !canAccessCharacter(characterId,authentication))
            throw new AccessDeniedException("Character does not belong to this account");
    }
}
