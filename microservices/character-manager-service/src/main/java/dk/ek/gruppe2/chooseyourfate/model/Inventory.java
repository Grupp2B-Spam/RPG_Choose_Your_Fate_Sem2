package dk.ek.gruppe2.chooseyourfate.model;

import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import lombok.AllArgsConstructor;
import lombok.Builder;

@Builder
@AllArgsConstructor
@Entity
@Table(name = "inventory")
public class Inventory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "character_id", nullable = false)
    // The database already deletes this row with its character: the migration that
    // introduced cascading foreign keys made every child of character_avatar go with
    // it. Saying so here keeps the mapping and the schema from disagreeing, and means
    // a generated schema behaves the same way the real one does.
    @OnDelete(action = OnDeleteAction.CASCADE)
    private CharacterAvatar character;

    public Inventory() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public CharacterAvatar getCharacter() { return character; }
    public void setCharacter(CharacterAvatar character) { this.character = character; }
}
