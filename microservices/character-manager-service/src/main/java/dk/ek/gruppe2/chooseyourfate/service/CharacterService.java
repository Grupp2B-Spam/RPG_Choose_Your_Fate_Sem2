package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.CharacterResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.CharacterStatsDTO;
import dk.ek.gruppe2.chooseyourfate.dto.CharacterViewResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.CreateCharacterRequestDTO;
import dk.ek.gruppe2.chooseyourfate.dto.MultipleCharacterViewsResponseDto;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.*;
import dk.ek.gruppe2.chooseyourfate.repository.*;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.StoredProcedureQuery;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class CharacterService {
    private final CharacterAvatarRepository characterAvatarRepository;
    private final RaceDetailsRepository raceDetailsRepository;
    private final CharacterDetailsRepository characterDetailsRepository;
    private final InventoryRepository inventoryRepository;
    private final EquipmentRepository equipmentRepository;

    public CharacterService(
            CharacterAvatarRepository characterAvatarRepository,
            RaceDetailsRepository raceDetailsRepository,
            CharacterDetailsRepository characterDetailsRepository,
            InventoryRepository inventoryRepository,
            EquipmentRepository equipmentRepository
    ) {
        this.characterAvatarRepository = characterAvatarRepository;
        this.characterDetailsRepository = characterDetailsRepository;
        this.raceDetailsRepository = raceDetailsRepository;
        this.inventoryRepository = inventoryRepository;
        this.equipmentRepository = equipmentRepository;
    }

    @PreAuthorize("hasRole('ADMIN')")
    public List<CharacterResponseDTO> getAllCharacters() {
        return characterAvatarRepository.findAll()
                .stream()
                .map(this::toDto)
                .toList();
    }

    public CharacterResponseDTO getCharacterById(Integer id) {
        return toDto(getOwnedCharacterEntity(id));
    }

    // Builds one SQL-backed character view so the frontend does not need separate character and detail requests.
    public MultipleCharacterViewsResponseDto getOwnedCharacterViews() {
        List<CharacterAvatar> characters = getOwnedCharacterEntities();

        List<CharacterViewResponseDTO> views = new ArrayList<>();

        for (CharacterAvatar character : characters) {
            CharacterDetails details = getCharacterDetailsEntity(character.getId());
            views.add(toViewDto(character, details));
        }

        return new MultipleCharacterViewsResponseDto(views);
    }

    @Transactional
    public CharacterResponseDTO createCharacter(CreateCharacterRequestDTO request) {

        String ownerSubject = GatewayIdentity.subject();

        RaceDetails raceDetails = raceDetailsRepository
                .findById(request.getRaceDetailsId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Race details not found with id: " + request.getRaceDetailsId()));

        if (request.getChapterId() == null || request.getSceneId() == null) {

            Integer startingChapter = raceDetails.getStartingChapter();

            if (startingChapter == null) {
                throw new ResourceNotFoundException(
                        "Starting chapter not configured for race details with id: "
                                + request.getRaceDetailsId());
            }

            Integer startingScene = raceDetails.getStartingScene();

            if (startingScene == null) {
                throw new ResourceNotFoundException(
                        "Starting scene not configured for race details with id: "
                                + request.getRaceDetailsId());
            }

            request.setChapterId(startingChapter);
            request.setSceneId(startingScene);
        }

        CharacterAvatar character = new CharacterAvatar();

        character.setOwnerSubject(ownerSubject);
        character.setChapter(request.getChapterId());
        character.setScene(request.getSceneId());
        character.setRaceDetails(raceDetails);
        character.setName(request.getName());
        character.setFlag("{}");

        character = characterAvatarRepository.save(character);

        CharacterDetails details = new CharacterDetails();
        details.setCharacter(character);
        details.setIntelligence(0);
        details.setCharisma(0);
        details.setFashion(0);

        characterDetailsRepository.save(details);

        Inventory inventory = new Inventory();
        inventory.setCharacter(character);

        inventoryRepository.save(inventory);

        Equipment equipment = new Equipment();
        equipment.setCharacter(character);

        equipmentRepository.save(equipment);

        return toDto(character);
    }

    /**
     * Refuses, on purpose.
     *
     * <p>This used to delete the row and publish nothing. StoryPathManager and
     * RecapManager both key their data on the character id, so every character deleted
     * this way left its choice history and its recaps behind with nothing left to join
     * them to — orphaned permanently, and silently.
     *
     * <p>Deleting a character is a distributed operation whether or not it is written as
     * one. It now goes through AccountManager's deletion saga, which flags the character
     * here and in both of those services, waits out the grace period, and deletes all
     * three together. The endpoint stays so that a caller still using it is told why
     * rather than quietly doing damage.
     */
    @Transactional
    public void deleteCharacter(Integer id) {
        CharacterAvatar character = getOwnedCharacterEntity(id);
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Character " + character.getId() + " cannot be deleted here: its choice history and recaps live in "
                        + "other services and would be orphaned. Request the deletion through the account service, "
                        + "which removes all three together.");
    }

    //Made to retreive all characters connected to the account that is logged in.
    public List<CharacterResponseDTO> getOwnedCharacters() {
        return getOwnedCharacterEntities().stream()
                .map(this::toDto)
                .toList();
    }

    private List<CharacterAvatar> getOwnedCharacterEntities() {
        return characterAvatarRepository.findByOwnerSubject(
                GatewayIdentity.subject());
    }

    // Loads the auto-created stats row for a character.
    private CharacterDetails getCharacterDetailsEntity(Integer characterId) {
        return characterDetailsRepository.findByIdWithCharacterView(characterId)
                .orElseThrow(() -> new ResourceNotFoundException("Character details not found for character id: " + characterId));
    }

    private CharacterResponseDTO toDto(CharacterAvatar character) {
        return new CharacterResponseDTO(
                character.getId(),
                character.getOwnerSubject(),
                character.getChapter(),
                character.getScene(),
                character.getRaceDetails().getId(),
                character.getName(),
                character.getFlag()
        );
    }

    public CharacterAvatar getOwnedCharacterEntity(Integer id) {
        return characterAvatarRepository
                .findByIdAndOwnerSubject(id, GatewayIdentity.subject())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Character not found with id: " + id));
    }

    // Maps character and detail data to the combined character view response.
    private CharacterViewResponseDTO toViewDto(
            CharacterAvatar character,
            CharacterDetails details
    ) {
        return new CharacterViewResponseDTO(
                character.getId(),
                character.getName(),
                character.getChapter(),
                character.getRaceDetails().getId(),
                character.getRaceDetails().getName(),
                new CharacterStatsDTO(
                        details.getIntelligence(),
                        details.getCharisma(),
                        details.getFashion()
                )
        );
    }
}
