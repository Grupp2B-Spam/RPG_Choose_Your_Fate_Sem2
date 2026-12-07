package dk.ek.gruppe2.recapmanager.model;
import jakarta.persistence.*;
@Entity @Table(name="character_ownership")
public class CharacterOwnership {
    @Id @Column(name="character_id") private Integer characterId;
    @Column(name="owner_subject",length=128) private String ownerSubject;
    @Version private Long version;
    protected CharacterOwnership() {}
    public CharacterOwnership(Integer characterId,String ownerSubject) { this.characterId=characterId;this.ownerSubject=ownerSubject; }
    public Integer getCharacterId() { return characterId; }
    public String getOwnerSubject() { return ownerSubject; }
    public void update(String ownerSubject) { this.ownerSubject=ownerSubject; }
}
