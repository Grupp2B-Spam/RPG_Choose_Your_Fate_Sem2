package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.CharacterDetailsResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.UpdateCharacterDetailsRequestDTO;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.CharacterDetails;
import dk.ek.gruppe2.chooseyourfate.repository.CharacterDetailsRepository;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CharacterDetailsService {

    private final CharacterDetailsRepository characterDetailsRepository;

    public CharacterDetailsService(CharacterDetailsRepository characterDetailsRepository) {
        this.characterDetailsRepository = characterDetailsRepository;
    }

    @PreAuthorize("hasRole('ADMIN')")
    public List<CharacterDetailsResponseDTO> getAllCharacterDetails() {
        return characterDetailsRepository.findAll()
                .stream()
                .map(this::toDto)
                .toList();
    }

    public CharacterDetailsResponseDTO getCharacterDetailsByCharacterId(Integer characterId) {
        return toDto(getCharacterDetailsEntity(characterId));
    }

    @Transactional
    public CharacterDetailsResponseDTO updateCharacterDetails(
            Integer characterId, UpdateCharacterDetailsRequestDTO request) {

        CharacterDetails details = getCharacterDetailsEntity(characterId);

        details.setIntelligence(request.getIntelligence());
        details.setCharisma(request.getCharisma());
        details.setFashion(request.getFashion());

        return toDto(characterDetailsRepository.save(details));
    }

    private CharacterDetails getCharacterDetailsEntity(Integer characterId) {
        return characterDetailsRepository
                .findByCharacterIdAndCharacter_OwnerSubject(
                        characterId, GatewayIdentity.subject())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Character details not found for character id: " + characterId));
    }

    private CharacterDetailsResponseDTO toDto(CharacterDetails details) {
        return new CharacterDetailsResponseDTO(
                details.getCharacterId(),
                details.getIntelligence(),
                details.getCharisma(),
                details.getFashion()
        );
    }
}
