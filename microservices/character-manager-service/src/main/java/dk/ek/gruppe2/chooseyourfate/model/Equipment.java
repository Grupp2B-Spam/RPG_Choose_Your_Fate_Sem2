package dk.ek.gruppe2.chooseyourfate.model;

import dk.ek.gruppe2.chooseyourfate.enums.EquipmentSlot;
import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import lombok.AllArgsConstructor;
import lombok.Builder;

@Builder
@AllArgsConstructor
@Entity
@Table(name = "equipment")
public class Equipment {

    @Id
    @Column(name = "character_id")
    private Integer characterId;

    @OneToOne
    @MapsId
    @JoinColumn(name = "character_id")
    // The database already deletes this row with its character: the migration that
    // introduced cascading foreign keys made every child of character_avatar go with
    // it. Saying so here keeps the mapping and the schema from disagreeing, and means
    // a generated schema behaves the same way the real one does.
    @OnDelete(action = OnDeleteAction.CASCADE)
    private CharacterAvatar character;

    @ManyToOne
    @JoinColumn(name = "head")
    private Item head;

    @ManyToOne
    @JoinColumn(name = "legs")
    private Item legs;

    @ManyToOne
    @JoinColumn(name = "chest")
    private Item chest;

    @ManyToOne
    @JoinColumn(name = "mainhand")
    private Item mainhand;

    public Equipment() {}

    public Integer getCharacterId() { return characterId; }
    public void setCharacterId(Integer characterId) { this.characterId = characterId; }

    public CharacterAvatar getCharacter() { return character; }
    public void setCharacter(CharacterAvatar character) { this.character = character; }

    public Item getHead() { return head; }
    public void setHead(Item head) { this.head = head; }

    public Item getLegs() { return legs; }
    public void setLegs(Item legs) { this.legs = legs; }

    public Item getChest() { return chest; }
    public void setChest(Item chest) { this.chest = chest; }

    public Item getMainhand() { return mainhand; }
    public void setMainhand(Item mainhand) { this.mainhand = mainhand; }

    public Item getItem(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> head;
            case CHEST -> chest;
            case LEGS -> legs;
            case MAINHAND -> mainhand;
        };
    }

    public void setItem(EquipmentSlot slot, Item item) {
        switch (slot) {
            case HEAD -> setHead(item);
            case CHEST -> setChest(item);
            case LEGS -> setLegs(item);
            case MAINHAND -> setMainhand(item);
        }
    }
}