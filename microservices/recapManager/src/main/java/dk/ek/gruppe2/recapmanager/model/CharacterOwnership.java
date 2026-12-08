package dk.ek.gruppe2.recapmanager.model;
import jakarta.persistence.*;
import org.hibernate.annotations.SQLRestriction;
@Entity @Table(name="character_ownership")
/*
 * A row flagged for an unfinished deletion is invisible to every read here, which is what
 * makes the ownership check refuse a character that is on its way out. The deletion
 * endpoints use native SQL, which this restriction does not apply to.
 */
@SQLRestriction("deletion_state = 'ACTIVE'")
public class CharacterOwnership {
    @Id @Column(name="character_id") private Integer characterId;
    @Column(name="owner_subject",length=128) private String ownerSubject;
    @Column(name="deletion_state",nullable=false,length=16) private String deletionState="ACTIVE";
    /** The saga holding this row, and the only one allowed to release or delete it. */
    @Column(name="deletion_saga_id",length=36) private String deletionSagaId;
    @Version private Long version;
    protected CharacterOwnership() {}
    public CharacterOwnership(Integer characterId,String ownerSubject) { this.characterId=characterId;this.ownerSubject=ownerSubject; }
    public Integer getCharacterId() { return characterId; }
    public String getOwnerSubject() { return ownerSubject; }
    public void update(String ownerSubject) { this.ownerSubject=ownerSubject; }
}
