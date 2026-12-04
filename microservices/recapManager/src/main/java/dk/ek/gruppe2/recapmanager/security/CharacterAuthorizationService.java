package dk.ek.gruppe2.recapmanager.security;
import dk.ek.gruppe2.recapmanager.model.CharacterOwnership;
import dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class CharacterAuthorizationService {
    private final CharacterAccessChecker checker;
    private final CharacterOwnershipRepository ownership;
    public CharacterAuthorizationService(CharacterAccessChecker checker,CharacterOwnershipRepository ownership) {
        this.checker=checker;this.ownership=ownership;
    }
    public void requireApplicationRole() {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof GatewayIdentity) || !authentication.isAuthenticated())
            throw new AccessDeniedException("A permitted account identity is required");
    }
    @Transactional
    public void acceptStoryPathOwnership(int characterId,String accountId) {
        requireApplicationRole();
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (characterId<=0 || !GatewayIdentity.validAccountId(accountId)
                || !accountId.equals(authentication.getName()))
            throw new AccessDeniedException("StoryPath character does not belong to this account");
        var saved=ownership.findById(characterId).orElse(null);
        if (saved==null) ownership.saveAndFlush(new CharacterOwnership(characterId,accountId));
        else if (!saved.getAccountId().equals(accountId)) { saved.update(accountId);ownership.saveAndFlush(saved); }
    }
    public boolean canAccessCharacter(Integer characterId,Authentication authentication) {
        return characterId!=null && characterId>0 && authentication instanceof GatewayIdentity
                && authentication.isAuthenticated() && authentication.getName()!=null && !authentication.getName().isBlank()
                && checker.canAccess(characterId,authentication.getName());
    }
    public void requireAccessToCharacter(Integer characterId) {
        requireApplicationRole();
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (characterId==null || characterId<=0 || !canAccessCharacter(characterId,authentication))
            throw new AccessDeniedException("Character does not belong to this account");
    }
}
