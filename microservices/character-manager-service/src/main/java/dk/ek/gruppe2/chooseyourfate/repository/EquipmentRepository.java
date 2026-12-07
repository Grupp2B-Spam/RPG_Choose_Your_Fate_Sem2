package dk.ek.gruppe2.chooseyourfate.repository;

import dk.ek.gruppe2.chooseyourfate.model.Equipment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EquipmentRepository extends JpaRepository<Equipment, Integer> {

    Optional<Equipment> findByCharacterIdAndCharacter_OwnerSubject(
            Integer characterId, String ownerSubject);
}