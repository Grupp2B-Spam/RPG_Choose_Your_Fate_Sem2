package dk.ek.gruppe2.recapmanager.model;
import jakarta.persistence.*;
@Entity @Table(name="character_ownership")
public class CharacterOwnership {
    @Id @Column(name="character_id") private Integer characterId;
    @Column(name="account_id",nullable=false,length=128) private String accountId;
    @Version private Long version;
    protected CharacterOwnership() {}
    public CharacterOwnership(Integer characterId,String accountId) { this.characterId=characterId;this.accountId=accountId; }
    public Integer getCharacterId() { return characterId; }
    public String getAccountId() { return accountId; }
    public void update(String accountId) { this.accountId=accountId; }
}
