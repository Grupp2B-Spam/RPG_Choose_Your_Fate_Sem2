package dk.ek.gruppe2.storypath;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ChoiceHistory {
    private final JdbcClient db;
    private final JourneyDeletion deletion;

    ChoiceHistory(JdbcClient db, JourneyDeletion deletion) {
        this.db = db;
        this.deletion = deletion;
    }

    @Transactional
    public void record(ChoiceEvent event) {
        // Lock the character's counter until its new choice commits.
        db.sql("""
                INSERT INTO character_journey (character_id) VALUES (:character)
                ON DUPLICATE KEY UPDATE last_sequence = last_sequence
                """).param("character", event.characterId()).update();
        var journey = db.sql("""
                SELECT last_sequence, deletion_state FROM character_journey
                WHERE character_id = :character FOR UPDATE
                """).param("character", event.characterId())
                .query((row, index) -> new Journey(row.getLong("last_sequence"), row.getString("deletion_state")))
                .single();
        if (journey.pending()) {
            // The character belongs to a deletion that has not finished, so it is not
            // playable and this beat must not join a history that is on its way out.
            // Rejecting sends the event to the dead-letter queue rather than dropping it,
            // which is what makes a choice arriving at this point something somebody can
            // find afterwards instead of a gap nobody can explain.
            throw new IllegalArgumentException("Character " + event.characterId() + " is pending deletion");
        }
        long sequence = Math.incrementExact(journey.lastSequence());
        try {
            db.sql("""
                    INSERT INTO player_choice (character_id, sequence_no, event_id, occurred_at, scene_id,
                        scene_version, choice_id, choice_label, beat, destination_scene_id)
                    VALUES (:character, :sequence, :eventId, :occurredAt, :sceneId,
                        :sceneVersion, :choiceId, :choiceLabel, :beat, :destination)
                    """)
                    .param("character", event.characterId())
                    .param("sequence", sequence)
                    .param("eventId", event.eventId())
                    .param("occurredAt", event.occurredAt())
                    .param("sceneId", event.sceneId())
                    .param("sceneVersion", event.sceneVersion())
                    .param("choiceId", event.choiceId())
                    .param("choiceLabel", event.choiceLabel())
                    .param("beat", event.beat())
                    .param("destination", event.destinationSceneId(), Types.VARCHAR)
                    .update();
        } catch (DuplicateKeyException duplicate) {
            var stored = db.sql("SELECT * FROM player_choice WHERE event_id = :eventId FOR UPDATE")
                    .param("eventId", event.eventId())
                    .query((row, index) -> eventFrom(row)).optional().orElseThrow(() -> duplicate);
            if (!stored.equals(event)) {
                throw new IllegalArgumentException("Event ID was reused with different choice data", duplicate);
            }
            return;
        }
        db.sql("UPDATE character_journey SET last_sequence = :sequence WHERE character_id = :character")
                .param("sequence", sequence).param("character", event.characterId()).update();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StoryPathPage read(String characterId, String issuer, String subject, long after, Long snapshot, int limit) {
        boolean ownsCharacter = db.sql("""
                SELECT 1 FROM character_owner
                WHERE character_id = :character AND issuer = :issuer AND subject = :subject
                """).param("character", characterId).param("issuer", issuer).param("subject", subject)
                .query(Integer.class).optional().isPresent();
        // A character whose history belongs to an unfinished deletion answers the same
        // way as one the caller does not own. Saying "pending deletion" instead would
        // turn the flag into a way of asking whether an account is on its way out.
        if (!ownsCharacter || deletion.isPending(characterId)) {
            throw new AccessDeniedException("Access to character history denied");
        }
        return readPage(characterId, after, snapshot, limit);
    }

    private StoryPathPage readPage(String characterId, long after, Long snapshot, int limit) {
        long latest = db.sql("SELECT last_sequence FROM character_journey WHERE character_id = :character")
                .param("character", characterId).query(Long.class).optional().orElse(0L);
        long boundary = snapshot == null ? latest : snapshot;
        if (after > boundary || boundary > latest) {
            throw new IllegalArgumentException("Cursor or snapshot is outside this character's history");
        }

        var rows = db.sql("""
                SELECT * FROM player_choice
                WHERE character_id = :character AND sequence_no > :after AND sequence_no <= :boundary
                ORDER BY sequence_no LIMIT :limit
                """).param("character", characterId).param("after", after).param("boundary", boundary)
                .param("limit", limit + 1)
                .query((row, index) -> new PlayerChoice(row.getLong("sequence_no"), eventFrom(row))).list();
        boolean hasMore = rows.size() > limit;
        return new StoryPathPage(characterId, boundary, hasMore,
                List.copyOf(rows.subList(0, Math.min(rows.size(), limit))));
    }

    private static ChoiceEvent eventFrom(ResultSet row) throws SQLException {
        return new ChoiceEvent(row.getString("event_id"), row.getString("occurred_at"),
                row.getString("character_id"), row.getString("scene_id"), row.getLong("scene_version"),
                row.getString("choice_id"), row.getString("choice_label"), row.getString("beat"),
                row.getString("destination_scene_id"));
    }

    private record Journey(long lastSequence, String deletionState) {
        boolean pending() {
            return "PENDING_DELETION".equals(deletionState);
        }
    }

    record StoryPathPage(String characterId, long snapshotSequence, boolean hasMore, List<PlayerChoice> choices) {}

    record PlayerChoice(long sequence, String eventId, String occurredAt, String characterId, String sceneId,
                        String sceneVersion, String choiceId, String choiceLabel, String beat, String destinationSceneId) {
        PlayerChoice(long sequence, ChoiceEvent event) {
            this(sequence, event.eventId(), event.occurredAt(), event.characterId(), event.sceneId(),
                    Long.toString(event.sceneVersion()), event.choiceId(), event.choiceLabel(), event.beat(),
                    event.destinationSceneId());
        }
    }
}
