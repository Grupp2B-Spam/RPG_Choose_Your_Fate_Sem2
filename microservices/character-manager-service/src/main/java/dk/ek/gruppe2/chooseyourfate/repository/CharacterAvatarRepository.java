package dk.ek.gruppe2.chooseyourfate.repository;

import dk.ek.gruppe2.chooseyourfate.model.CharacterAvatar;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CharacterAvatarRepository
        extends JpaRepository<CharacterAvatar, Integer> {

    List<CharacterAvatar> findByOwnerSubject(String ownerSubject);

    Optional<CharacterAvatar> findByIdAndOwnerSubject(
            Integer id, String ownerSubject);

    long countByOwnerSubject(String ownerSubject);

    boolean existsByRaceDetails_Id(Integer raceDetailsId);
}