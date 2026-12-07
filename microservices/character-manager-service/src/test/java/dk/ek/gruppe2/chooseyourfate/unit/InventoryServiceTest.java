package dk.ek.gruppe2.chooseyourfate.unit;

import dk.ek.gruppe2.chooseyourfate.enums.DefinitionStatus;
import dk.ek.gruppe2.chooseyourfate.exception.ResourceNotFoundException;
import dk.ek.gruppe2.chooseyourfate.model.*;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryHasItemRepository;
import dk.ek.gruppe2.chooseyourfate.repository.InventoryRepository;
import dk.ek.gruppe2.chooseyourfate.repository.ProcessedOperationRepository;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import dk.ek.gruppe2.chooseyourfate.service.InventoryService;
import dk.ek.gruppe2.chooseyourfate.service.ItemService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private InventoryHasItemRepository inventoryHasItemRepository;

    @Mock
    private ProcessedOperationRepository processedOperationRepository;

    @Mock
    private ItemService itemService;

    @InjectMocks
    private InventoryService inventoryService;

    private MockedStatic<GatewayIdentity> gatewayIdentity;

    private Inventory inventory;

    private static final int INVENTORY_ID = 1;
    private static final int ITEM_ID = 1;
    private static final String OWNER_SUBJECT = "test-user";
    private static final String OPERATION_ID = "test-operation";

    @BeforeEach
    void setUp() {
        gatewayIdentity = mockStatic(GatewayIdentity.class);
        gatewayIdentity.when(GatewayIdentity::subject)
                .thenReturn(OWNER_SUBJECT);

        inventory = mock(Inventory.class);

        when(inventoryRepository
                .findByIdAndCharacter_OwnerSubject(
                        INVENTORY_ID, OWNER_SUBJECT))
                .thenReturn(Optional.of(inventory));
    }

    @AfterEach
    void tearDown() {
        gatewayIdentity.close();
    }

    @Test
    void shouldDecreaseAmountWhenRemovingItem() {
        // Arrange
        InventoryHasItem existing = new InventoryHasItem();
        existing.setAmount(2);

        when(inventoryHasItemRepository.findById(
                new InventoryHasItemId(ITEM_ID, INVENTORY_ID)))
                .thenReturn(Optional.of(existing));

        // Act
        inventoryService.removeItem(INVENTORY_ID, ITEM_ID);

        // Assert
        assertEquals(1, existing.getAmount());
        verify(inventoryHasItemRepository).save(existing);
        verify(inventoryHasItemRepository, never()).delete(existing);
    }

    @Test
    void shouldDeleteItemWhenAmountIsOne() {
        // Arrange
        InventoryHasItem existing = new InventoryHasItem();
        existing.setAmount(1);

        when(inventoryHasItemRepository.findById(
                new InventoryHasItemId(ITEM_ID, INVENTORY_ID)))
                .thenReturn(Optional.of(existing));

        // Act
        inventoryService.removeItem(INVENTORY_ID, ITEM_ID);

        // Assert
        verify(inventoryHasItemRepository).delete(existing);
        verify(inventoryHasItemRepository, never()).save(existing);
    }

    @Test
    void shouldThrowExceptionWhenRemovingNonexistentItem() {
        // Arrange
        when(inventoryHasItemRepository.findById(
                new InventoryHasItemId(ITEM_ID, INVENTORY_ID)))
                .thenReturn(Optional.empty());

        // Act & Assert
        assertThrows(ResourceNotFoundException.class,
                () -> inventoryService.removeItem(
                        INVENTORY_ID, ITEM_ID));

        verify(inventoryHasItemRepository, never()).save(any());
        verify(inventoryHasItemRepository, never()).delete(any());
    }

    @Test
    void shouldIgnoreAlreadyProcessedOperation() {
        // Arrange
        CharacterAvatar character = mock(CharacterAvatar.class);

        when(inventory.getId()).thenReturn(INVENTORY_ID);
        when(inventory.getCharacter()).thenReturn(character);
        when(character.getName()).thenReturn("Test Character");

        when(inventoryHasItemRepository.findByInventory_Id(INVENTORY_ID))
                .thenReturn(List.of());

        when(processedOperationRepository.claimOperation(OPERATION_ID))
                .thenReturn(0);

        // Act
        inventoryService.addItemToInventory(
                INVENTORY_ID, ITEM_ID, OPERATION_ID);

        // Assert
        verifyNoInteractions(itemService);
        verify(inventoryHasItemRepository, never()).save(any());
        verify(inventoryHasItemRepository, never()).delete(any());
    }

    @Test
    void shouldRejectRetiredItem() {
        // Arrange
        Item item = mock(Item.class);

        when(processedOperationRepository.claimOperation(OPERATION_ID))
                .thenReturn(1);

        when(itemService.getItemEntity(ITEM_ID))
                .thenReturn(item);

        when(item.getStatus())
                .thenReturn(DefinitionStatus.RETIRED);

        // Act
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> inventoryService.addItemToInventory(
                        INVENTORY_ID, ITEM_ID, OPERATION_ID));

        // Assert
        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(inventoryHasItemRepository, never()).save(any());
    }
}