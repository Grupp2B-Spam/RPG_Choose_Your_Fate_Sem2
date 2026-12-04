package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.*;
import dk.ek.gruppe2.chooseyourfate.enums.EquipmentSlot;
import dk.ek.gruppe2.chooseyourfate.model.Equipment;
import dk.ek.gruppe2.chooseyourfate.model.Inventory;
import dk.ek.gruppe2.chooseyourfate.model.Item;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.util.ArrayList;

@Service
public class LoadoutService {

    private final EquipmentService equipmentService;
    private final ItemService itemService;
    private final InventoryService inventoryService;

    public LoadoutService(EquipmentService equipmentService, ItemService itemService, InventoryService inventoryService) {
        this.equipmentService = equipmentService;
        this.itemService = itemService;
        this.inventoryService = inventoryService;
    }


    public LoadoutResponseDTO getLoadoutByCharacterId(Integer characterId) {
        EquipmentResponseDTO equipment = equipmentService.getEquipmentByCharacterId(characterId);
        InventoryResponseDTO inventory = inventoryService.getInventoryByCharacterId(characterId);
        return toDto(equipment, inventory);
    }

    @Transactional
    public LoadoutResponseDTO unequipItem(Integer characterId, Integer itemId, String operationsId) {
        Item item = itemService.getItemEntity(itemId);
        Inventory inventory = inventoryService.getInventoryEntityByCharacterId(characterId);
        Equipment equipment = equipmentService.getEquipmentEntity(characterId);
        EquipmentSlot slot = equipmentService.validateItemEquipped(equipment, item);
        equipment.setItem(slot, null);
        EquipmentResponseDTO updatedEquipment = equipmentService.updateEquipment(equipment);
        InventoryResponseDTO updatedInventory = inventoryService.addItemToInventory(inventory.getId(), itemId, operationsId);
        return toDto(updatedEquipment, updatedInventory);
    }

    @Transactional
    public LoadoutResponseDTO equipItem(Integer characterId, Integer itemId, String operationId) {
        Item item = itemService.getItemEntity(itemId);
        Inventory inventory = inventoryService.getInventoryEntityByCharacterId(characterId);
        Equipment equipment = equipmentService.getEquipmentEntity(characterId);
        InventoryResponseDTO updatedInventory;
        inventoryService.validateItemInInventory(inventory.getId(), itemId);
        EquipmentSlot slot = equipmentService.requireEquipmentSlot(item);
        Item currentlyEquippedItem = equipment.getItem(slot);
        equipment.setItem(slot, item);
        EquipmentResponseDTO updatedEquipment = equipmentService.updateEquipment(equipment);
        inventoryService.removeItem(inventory.getId(), itemId);
        if (currentlyEquippedItem != null && currentlyEquippedItem.getId() != null) {
            updatedInventory = inventoryService.addItemToInventory(inventory.getId(), currentlyEquippedItem.getId(), operationId);
        }   else {
            updatedInventory = inventoryService.getInventoryByCharacterId(characterId);
        }
        return toDto(updatedEquipment, updatedInventory);
    }

    public LoadoutResponseDTO toDto(EquipmentResponseDTO equipment, InventoryResponseDTO inventory) {
        ArrayList<ItemResponseDTO> equippedItems = new ArrayList<>();
        equippedItems.add(equipment.headItem());
        equippedItems.add(equipment.chestItem());
        equippedItems.add(equipment.legsItem());
        equippedItems.add(equipment.mainhandItem());
        return new LoadoutResponseDTO(inventory.getInventoryId(), equippedItems, inventory.getItems());
    }
}