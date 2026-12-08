package dk.ek.gruppe2.chooseyourfate.model;

import dk.ek.gruppe2.chooseyourfate.enums.DeletionState;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

@Entity
@Getter
@Setter
@Table(name = "character_avatar")
/*
 * A character flagged for an unfinished deletion is invisible to every read in this
 * service: listing, loading by id, and the ownership joins the inventory and equipment
 * lookups go through.
 *
 * The restriction is here rather than in each query on purpose. There are five places
 * that reach a character, directly or through a join, and a rule that has to be
 * remembered in five places is a rule that will be forgotten in one of them — most likely
 * the next one somebody adds. The deletion endpoints work in native SQL, which this does
 * not apply to, so the saga can still see what it has marked.
 */
@SQLRestriction("deletion_state = 'ACTIVE'")
public class CharacterAvatar {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "owner_subject", nullable = false, length = 128)
    private String ownerSubject;

    @Enumerated(EnumType.STRING)
    @Column(name = "deletion_state", nullable = false, length = 16)
    private DeletionState deletionState = DeletionState.ACTIVE;

    /** The saga holding this row, and the only one allowed to release or delete it. */
    @Column(name = "deletion_saga_id", length = 36)
    private String deletionSagaId;

    @Column
    private Integer chapterId;

    @Column
    private Integer sceneId;

    @ManyToOne(optional = false)
    @JoinColumn(name = "race_detail_id", nullable = false)
    private RaceDetails raceDetails;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(nullable = false, columnDefinition = "json")
    private String flag;

    public CharacterAvatar() {}


    public Integer getChapter() { return chapterId; }
    public void setChapter(Integer chapterId) { this.chapterId = chapterId; }

    public Integer getScene() { return sceneId; }
    public void setScene(Integer sceneId) { this.sceneId = sceneId; }

    public RaceDetails getRaceDetails() { return raceDetails; }
    public void setRaceDetails(RaceDetails raceDetails) { this.raceDetails = raceDetails; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getFlag() { return flag; }
    public void setFlag(String flag) { this.flag = flag; }
}
