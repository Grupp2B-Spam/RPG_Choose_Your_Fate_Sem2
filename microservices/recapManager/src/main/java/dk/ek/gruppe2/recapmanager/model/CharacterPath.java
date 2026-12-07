package dk.ek.gruppe2.recapmanager.model;

import dk.ek.gruppe2.recapmanager.enums.AiRequestType;
import jakarta.persistence.*;
import org.hibernate.annotations.SQLRestriction;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

@Builder
@AllArgsConstructor
@Entity
@Table(name = "character_path", uniqueConstraints = @UniqueConstraint(
        name = "uk_character_path_format", columnNames = {"character_id", "request_type"}))
/*
 * The recap of a character whose deletion is under way is not served, listed or updated.
 * The restriction sits on the entity rather than on each query so the rule cannot be
 * forgotten by the next query somebody adds; the saga's own steps use native SQL.
 */
@SQLRestriction("deletion_state = 'ACTIVE'")
public class CharacterPath {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "character_id", nullable = false)
    private Integer characterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_type", nullable = false)
    @Builder.Default
    private AiRequestType requestType = AiRequestType.PATH_SUMMARY;

    @Column(name = "last_processed_sequence", nullable = false)
    private long lastProcessedSequence;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(columnDefinition = "LONGTEXT")
    private String summary;

    @Column(columnDefinition = "DATETIME", name = "summary_updated_at")
    private LocalDateTime summaryUpdatedAt;

    @Builder.Default
    @Column(name = "deletion_state", nullable = false, length = 16)
    private String deletionState = "ACTIVE";

    /** The saga holding this row, and the only one allowed to release or delete it. */
    @Column(name = "deletion_saga_id", length = 36)
    private String deletionSagaId;


    public CharacterPath() {}

    /**
     * A new recap is active.
     *
     * <p>Set here rather than left to the field initialiser: the builder default is
     * compiled away from the other construction paths, and the service creates these with
     * {@code new}, so a null would reach a column that does not take one.
     */
    @PrePersist
    void defaultDeletionState() {
        if (deletionState == null) {
            deletionState = "ACTIVE";
        }
    }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getCharacterId() { return characterId; }
    public void setCharacterId(Integer characterId) { this.characterId = characterId; }

    public AiRequestType getRequestType() { return requestType; }
    public void setRequestType(AiRequestType requestType) { this.requestType = requestType; }
    public long getLastProcessedSequence() { return lastProcessedSequence; }
    public void setLastProcessedSequence(long sequence) { this.lastProcessedSequence = sequence; }
    public Long getVersion() { return version; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public LocalDateTime getSummaryUpdatedAt() {
        return summaryUpdatedAt;
    }

    public void setSummaryUpdatedAt(LocalDateTime summaryUpdatedAt) {
        this.summaryUpdatedAt = summaryUpdatedAt;
    }

}
