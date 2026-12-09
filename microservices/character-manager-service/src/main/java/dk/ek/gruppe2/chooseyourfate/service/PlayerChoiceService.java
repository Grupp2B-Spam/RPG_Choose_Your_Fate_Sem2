package dk.ek.gruppe2.chooseyourfate.service;

import dk.ek.gruppe2.chooseyourfate.dto.PlayerChoicePayload;
import dk.ek.gruppe2.chooseyourfate.handlers.RabbitEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlayerChoiceService {
    private static final Logger log = LoggerFactory.getLogger(PlayerChoiceService.class);
    private final JdbcTemplate jdbc;

    public PlayerChoiceService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public void apply(RabbitEvent<PlayerChoicePayload> event) {
        int characterId;
        int sourceId;
        Integer destinationId;
        try {
            if (event == null || !"player-choice.made".equals(event.getEventType()) || event.getSchemaVersion() != 1)
                throw new IllegalArgumentException("Unsupported event");
            var choice = event.getPayload();
            characterId = positiveId(choice.characterId());
            sourceId = positiveId(choice.sceneId());
            destinationId = choice.destinationSceneId() == null ? null : positiveId(choice.destinationSceneId());
        } catch (RuntimeException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid player-choice event", invalid);
        }
        if (destinationId == null) return;
        int updated = jdbc.update("UPDATE character_avatar SET scene_id = ? WHERE id = ? AND scene_id = ? AND deletion_state = 'ACTIVE'",
                destinationId, characterId, sourceId);
        if (updated == 0) log.warn("Player choice {} did not match the character's active current scene", event.getEventId());
    }

    private static int positiveId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,9}")) throw new IllegalArgumentException("Invalid ID");
        return Integer.parseInt(value);
    }
}
