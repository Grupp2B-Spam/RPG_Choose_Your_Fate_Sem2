package dk.ek.gruppe2.chooseyourfate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dk.ek.gruppe2.chooseyourfate.dto.PlayerChoicePayload;
import dk.ek.gruppe2.chooseyourfate.handlers.RabbitEvent;
import dk.ek.gruppe2.chooseyourfate.service.PlayerChoiceService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.jdbc.core.JdbcTemplate;

class PlayerChoiceServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlayerChoiceService service = new PlayerChoiceService(jdbc);

    private RabbitEvent<PlayerChoicePayload> event(String destination) {
        var event = new RabbitEvent<PlayerChoicePayload>();
        event.setEventType("player-choice.made");
        event.setSchemaVersion(1);
        event.setPayload(new PlayerChoicePayload("7", "3", destination));
        return event;
    }

    @Test void updatesOnlyWhenCurrentSceneMatches() {
        service.apply(event("4"));
        verify(jdbc).update(contains("scene_id = ? AND deletion_state = 'ACTIVE'"), eq(4), eq(7), eq(3));
    }

    @Test void terminalChoiceDoesNotMoveCharacter() {
        service.apply(event(null));
        verifyNoInteractions(jdbc);
    }

    @Test void malformedIdsAreRejected() {
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> service.apply(event("not-a-number")));
        verifyNoInteractions(jdbc);
    }
}
