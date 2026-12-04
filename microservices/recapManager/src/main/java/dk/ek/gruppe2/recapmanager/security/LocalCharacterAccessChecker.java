package dk.ek.gruppe2.recapmanager.security;
import dk.ek.gruppe2.recapmanager.repository.CharacterOwnershipRepository;
import org.springframework.stereotype.Component;
@Component
public class LocalCharacterAccessChecker implements CharacterAccessChecker {
    private final CharacterOwnershipRepository repository;
    public LocalCharacterAccessChecker(CharacterOwnershipRepository repository) { this.repository=repository; }
    public boolean canAccess(Integer characterId,String accountId) {
        return repository.findById(characterId).map(owner -> owner.getAccountId().equals(accountId)).orElse(false);
    }
}
