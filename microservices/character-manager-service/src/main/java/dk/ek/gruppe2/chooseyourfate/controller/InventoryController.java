package dk.ek.gruppe2.chooseyourfate.controller;

import dk.ek.gruppe2.chooseyourfate.dto.InventoryResponseDTO;
import dk.ek.gruppe2.chooseyourfate.service.InventoryService;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/choose-your-fate/inventories")
public class InventoryController {

    InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/{characterId}")
    public InventoryResponseDTO getInventoryByCharacterId(@PathVariable Integer characterId) {
        return inventoryService.getInventoryByCharacterId(characterId);
    }

    @PostMapping("/{inventoryId}/items/{itemId}")
    public InventoryResponseDTO addItemToInventory(@PathVariable Integer inventoryId, @PathVariable Integer itemId, @Parameter(description = "Unique operation ID", required = true)
    @RequestHeader("Idempotency-Key") UUID operationId) {
        return inventoryService.addItemToInventory(inventoryId, itemId, operationId.toString());
    }

    @PostMapping("/{inventoryId}/items/{itemId}/use")
    public void removeItem(@PathVariable Integer inventoryId, @PathVariable Integer itemId) {
        inventoryService.removeItem(inventoryId, itemId);
    }
}
