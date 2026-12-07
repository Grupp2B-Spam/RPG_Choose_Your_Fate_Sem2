package dk.ek.gruppe2.recapmanager.security;
import dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository;
import org.springframework.stereotype.Component;
@Component
public class LocalCharacterAccessChecker implements CharacterAccessChecker {
    private final CharacterOwnershipRepository repository;
    public LocalCharacterAccessChecker(CharacterOwnershipRepository repository) { this.repository=repository; }
    public boolean canAccess(Integer characterId,String ownerSubject) {
        return repository.findById(characterId).map(owner -> ownerSubject.equals(owner.getOwnerSubject())).orElse(false);
    }
}
