package dk.ek.gruppe2.chooseyourfate.repository;

import dk.ek.gruppe2.chooseyourfate.model.Inventory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface InventoryRepository extends JpaRepository<Inventory, Integer> {

    Optional<Inventory> findByCharacter_IdAndCharacter_OwnerSubject(
            Integer characterId, String ownerSubject);

    Optional<Inventory> findByIdAndCharacter_OwnerSubject(
            Integer inventoryId, String ownerSubject);
}