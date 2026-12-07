package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.EquipmentResponseDTO;
import dk.ek.gruppe2.chooseyourfate.enums.EquipmentSlot;
import dk.ek.gruppe2.chooseyourfate.enums.ItemType;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.Equipment;
import dk.ek.gruppe2.chooseyourfate.model.Item;
import dk.ek.gruppe2.chooseyourfate.repository.EquipmentRepository;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryHasItemRepository;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class EquipmentService{

    private final EquipmentRepository equipmentRepository;
    private final ItemService itemService;

    public EquipmentService(
            EquipmentRepository equipmentRepository,
            ItemService itemService) {

        this.equipmentRepository = equipmentRepository;
        this.itemService = itemService;
    }

    @PreAuthorize("hasRole('ADMIN')")
    public List<EquipmentResponseDTO> getAllEquipment() {
        return equipmentRepository.findAll()
                .stream()
                .map(this::toDto)
                .toList();
    }

    public EquipmentResponseDTO getEquipmentByCharacterId(Integer characterId) {
        return toDto(getEquipmentEntity(characterId));
    }


    public EquipmentResponseDTO updateEquipment(Equipment equipment) {
        getEquipmentEntity(equipment.getCharacterId());

        Equipment updatedEquipment = equipmentRepository.save(equipment);
        return toDto(updatedEquipment);
    }

    public Equipment getEquipmentEntity(Integer characterId) {
        return equipmentRepository
                .findByCharacterIdAndCharacter_OwnerSubject(
                        characterId, GatewayIdentity.subject())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Equipment not found for character id: " + characterId));
    }

    private EquipmentResponseDTO toDto(Equipment equipment) {
        return new EquipmentResponseDTO(
                equipment.getCharacterId(),
                equipment.getHead() == null ? null : itemService.toDto(equipment.getHead()),
                equipment.getChest() == null ? null : itemService.toDto(equipment.getChest()),
                equipment.getLegs() == null ? null : itemService.toDto(equipment.getLegs()),
                equipment.getMainhand() == null ? null : itemService.toDto(equipment.getMainhand())
        );
    }

    EquipmentSlot requireEquipmentSlot(Item item) {
        if (item.getType() != ItemType.EQUIPMENT || item.getSlot() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Item must be equipment with a slot");
        }
        return item.getSlot();
    }

    public void validateItemEquipped(Integer characterId, Item item) {
        validateItemEquipped(getEquipmentEntity(characterId), item);
    }

    EquipmentSlot validateItemEquipped(Equipment equipment, Item item) {
        EquipmentSlot slot = requireEquipmentSlot(item);
        Item equippedItem = equipment.getItem(slot);
        if (equippedItem == null || !equippedItem.getId().equals(item.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Character does not have this item equipped");
        }
        return slot;
    }
}
