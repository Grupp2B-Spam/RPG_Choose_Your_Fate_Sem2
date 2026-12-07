package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.ItemDefinitionPayload;
import dk.ek.gruppe2.chooseyourfate.dto.ItemRequestDTO;
import dk.ek.gruppe2.chooseyourfate.dto.ItemResponseDTO;
import dk.ek.gruppe2.chooseyourfate.enums.DefinitionStatus;
import dk.ek.gruppe2.chooseyourfate.enums.EquipmentSlot;
import dk.ek.gruppe2.chooseyourfate.enums.ItemType;
import dk.ek.gruppe2.chooseyourfate.model.Item;
import dk.ek.gruppe2.chooseyourfate.repository.ItemRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ItemService {

    ItemRepository itemRepository;

    public ItemService(ItemRepository itemRepository) {
        this.itemRepository = itemRepository;
    }

    public List<ItemResponseDTO> getAllItems() {
        List<Item> items = itemRepository.findAll();
        List<ItemResponseDTO> response = items.stream().map((item -> new ItemResponseDTO(item))).toList();
        return response;
    }

    public ItemResponseDTO findById(Integer id) {
        Item item = itemRepository.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        ItemResponseDTO response = new ItemResponseDTO(item);
        return response;
    }


    @Transactional
    public void updateItemDefinition(ItemDefinitionPayload payload) {

        Item item = itemRepository.findById(payload.getItemId())
                .orElseGet(() -> {
                    Item newItem = new Item();
                    newItem.setId(payload.getItemId());
                    return newItem;
                });

        if (payload.getItemVersion() <= item.getItemVersion()) {
            return;
        }

        item.setType(ItemType.valueOf(payload.getType()));

        item.setSlot(payload.getSlot() == null
                ? null
                : EquipmentSlot.valueOf(payload.getSlot()));

        item.setItemVersion(payload.getItemVersion());

        item.setStatus(DefinitionStatus.valueOf(payload.getStatus()));

        itemRepository.save(item);
    }

    public Item getItemEntity(Integer id) {
        return itemRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public ItemResponseDTO toDto(Item item) {
        return new ItemResponseDTO(item);
    }

}
