package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.RaceDefinitionPayload;
import dk.ek.gruppe2.chooseyourfate.dto.RaceDetailsRequestDTO;
import dk.ek.gruppe2.chooseyourfate.dto.RaceDetailsResponseDTO;
import dk.ek.gruppe2.chooseyourfate.exception.DuplicateResourceException;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.RaceDetails;
import dk.ek.gruppe2.chooseyourfate.repository.CharacterAvatarRepository;
import dk.ek.gruppe2.chooseyourfate.repository.RaceDetailsRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class RaceDetailsService {

    private final RaceDetailsRepository raceDetailsRepository;

    public RaceDetailsService(
            RaceDetailsRepository raceDetailsRepository,
            CharacterAvatarRepository characterAvatarRepository
    ) {
        this.raceDetailsRepository = raceDetailsRepository;
    }

    public List<RaceDetailsResponseDTO> getAllRaceDetails() {
        return raceDetailsRepository.findAll()
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public void updateRaceDefinition(RaceDefinitionPayload payload) {
        RaceDetails raceDetails = raceDetailsRepository
                .findById(payload.raceId())
                .orElseGet(() -> {
                    RaceDetails newRace = new RaceDetails();
                    newRace.setId(payload.raceId());
                    return newRace;
                });

        if (payload.raceVersion() <= raceDetails.getRaceVersion()) {
            return;
        }

        raceDetails.setName(payload.name());
        raceDetails.setStartingChapter(payload.startingChapterId());
        raceDetails.setStartingScene(payload.startingSceneId());
        raceDetails.setRaceVersion(payload.raceVersion());

        raceDetailsRepository.save(raceDetails);
    }

    public RaceDetailsResponseDTO getRaceDetailsById(Integer id) {
        return toDto(getRaceDetailsEntity(id));
    }

    private RaceDetails getRaceDetailsEntity(Integer id) {
        return raceDetailsRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Race details not found with id: " + id));
    }

    private RaceDetailsResponseDTO toDto(RaceDetails raceDetails) {
        return new RaceDetailsResponseDTO(raceDetails.getId(), raceDetails.getName(), raceDetails.getStartingChapter());
    }
}
