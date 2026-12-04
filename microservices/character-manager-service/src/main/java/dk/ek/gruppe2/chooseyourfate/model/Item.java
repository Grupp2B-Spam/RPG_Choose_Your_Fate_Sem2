package dk.ek.gruppe2.chooseyourfate.model;


import dk.ek.gruppe2.chooseyourfate.enums.DefinitionStatus;
import dk.ek.gruppe2.chooseyourfate.enums.EquipmentSlot;
import dk.ek.gruppe2.chooseyourfate.enums.ItemType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "item")
public class Item {

    @Id
    private Integer id;

    @Column(length = 45)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    private ItemType type;

    @Enumerated(EnumType.STRING)
    private EquipmentSlot slot;

    @Column(name = "item_version", nullable = false)
    private int itemVersion = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private DefinitionStatus status = DefinitionStatus.ACTIVE;

    public Item() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public ItemType getType() { return type; }
    public void setType(ItemType type) { this.type = type; }

    public EquipmentSlot getSlot() { return slot; }
    public void setSlot(EquipmentSlot slot) { this.slot = slot; }
}
