package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.InventoryHasItemResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.InventoryResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.ItemResponseDTO;
import dk.ek.gruppe2.chooseyourfate.enums.DefinitionStatus;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.Inventory;
import dk.ek.gruppe2.chooseyourfate.model.InventoryHasItem;
import dk.ek.gruppe2.chooseyourfate.model.InventoryHasItemId;
import dk.ek.gruppe2.chooseyourfate.model.Item;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryHasItemRepository;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryRepository;
import dk.ek.gruppe2.chooseyourfate.repository.ProcessedOperationRepository;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class InventoryService {

    private final ItemService itemService;
    private final InventoryRepository inventoryRepository;
    private final InventoryHasItemRepository inventoryHasItemRepository;
    private final ProcessedOperationRepository processedOperationRepository;

    public InventoryService(InventoryRepository inventoryRepository, InventoryHasItemRepository inventoryHasItemRepository, ItemService itemService, ProcessedOperationRepository processedOperationRepository) {
        this.inventoryRepository = inventoryRepository;
        this.inventoryHasItemRepository = inventoryHasItemRepository;
        this.itemService = itemService;
        this.processedOperationRepository = processedOperationRepository;
    }

    public InventoryResponseDTO getInventoryByCharacterId(Integer characterId) {
        Inventory inventory = getInventoryEntityByCharacterId(characterId);
        return toInventoryResponseDTO(inventory);
    }

    public Inventory getInventoryEntityByCharacterId(Integer characterId) {
        return inventoryRepository
                .findByCharacter_IdAndCharacter_OwnerSubject(
                        characterId, GatewayIdentity.subject())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Inventory not found with character id: " + characterId));
    }

    @Transactional
    public void removeItem(Integer inventoryId, Integer itemId) {
        getOwnedInventoryEntity(inventoryId);

        InventoryHasItem existing = inventoryHasItemRepository
                .findById(new InventoryHasItemId(itemId, inventoryId))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Item not found in inventory"));

        if (existing.getAmount() > 1) {
            existing.setAmount(existing.getAmount() - 1);
            inventoryHasItemRepository.save(existing);
        } else if (existing.getAmount() == 1) {
            inventoryHasItemRepository.delete(existing);
        } else {
            throw new ResourceNotFoundException(
                    "Item exists in inventory but amount is less than 1");
        }
    }

    @Transactional
    public InventoryResponseDTO addItemToInventory(
            Integer inventoryId, Integer itemId, String operationId) {

        Inventory inventory = getOwnedInventoryEntity(inventoryId);

        if (processedOperationRepository.claimOperation(operationId) == 0) {
            return toInventoryResponseDTO(inventory);
        }

        Item item = itemService.getItemEntity(itemId);

        if (item.getStatus() == DefinitionStatus.RETIRED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Retired items cannot be added to inventories"
            );
        }

        if (inventoryHasItemRepository.existsByInventoryIdAndItemId(
                inventoryId, itemId)) {

            InventoryHasItem existing = inventoryHasItemRepository
                    .findById(new InventoryHasItemId(itemId, inventoryId))
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND));

            existing.setAmount(existing.getAmount() + 1);
            inventoryHasItemRepository.save(existing);
        } else {
            inventoryHasItemRepository.save(
                    new InventoryHasItem(item, inventory, 1));
        }

        return toInventoryResponseDTO(inventory);
    }

    public InventoryHasItemResponseDTO toInventoryHasItemDTO(InventoryHasItem itemInInventory) {
        ItemResponseDTO itemResponseDTO= itemService.toDto(itemInInventory.getItem());
        return new InventoryHasItemResponseDTO(itemInInventory.getAmount(), itemResponseDTO);
    }

    public InventoryResponseDTO toInventoryResponseDTO(Inventory inventory) {
        List<InventoryHasItem> inventoryHasItemList = inventoryHasItemRepository.findByInventory_Id(inventory.getId());
        List<InventoryHasItemResponseDTO> inventoryHasItemResponseDTOS = inventoryHasItemList.stream().map((this::toInventoryHasItemDTO)).toList();
        InventoryResponseDTO response = new InventoryResponseDTO(inventory.getId(), inventory.getCharacter().getName(), inventoryHasItemResponseDTOS);
        return response;
    }

    public Inventory getOwnedInventoryEntity(Integer inventoryId) {
        return inventoryRepository
                .findByIdAndCharacter_OwnerSubject(
                        inventoryId, GatewayIdentity.subject())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Inventory not found with id: " + inventoryId));
    }


    public void validateItemInInventory(Integer inventoryId, Integer itemId) {
        getOwnedInventoryEntity(inventoryId);

        if (!inventoryHasItemRepository.existsByInventoryIdAndItemId(
                inventoryId, itemId)) {
            throw new ResourceNotFoundException(
                    "Item not found in inventory");
        }
    }
}
