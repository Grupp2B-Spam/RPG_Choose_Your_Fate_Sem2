package dk.chooseyourfate.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class SceneControllerTest {
    private static final String TOKEN = "Bearer test-token";
    private final SceneRepository repository = mock(SceneRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final StoryPathClient storyPath = mock(StoryPathClient.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SceneController controller = new SceneController(repository, rabbit, json, storyPath, "start");

    @Test
    void servesStartingSceneForAnOwnedCharacterWithNoChoices() {
        when(storyPath.latestChoice("char-1", TOKEN)).thenReturn(Optional.empty());
        when(repository.findById("start")).thenReturn(Optional.of(new SceneDocument(
                "start", 1, "Start", "A fork", List.of(), false)));

        assertEquals("start", controller.getScene("start", "char-1", TOKEN).getBody().id());
        verify(storyPath).latestChoice("char-1", TOKEN);
    }

    @Test
    void retriesUntilTheLatestChoiceHasBeenRecorded() {
        when(storyPath.latestChoice("char-1", TOKEN)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new StoryPathClient.ChoiceDestination("mill")));
        when(repository.findById("mill")).thenReturn(Optional.of(new SceneDocument(
                "mill", 1, "Mill", "An old mill", List.of(), false)));

        assertEquals("mill", controller.getScene("mill", "char-1", TOKEN).getBody().id());
        verify(storyPath, times(2)).latestChoice("char-1", TOKEN);
    }

    @Test
    void terminalChoiceDoesNotReopenStartingScene() {
        when(storyPath.latestChoice("char-1", TOKEN)).thenReturn(
                Optional.of(new StoryPathClient.ChoiceDestination(null)));

        var error = assertThrows(ResponseStatusException.class,
                () -> controller.getScene("start", "char-1", TOKEN));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        verify(storyPath, times(3)).latestChoice("char-1", TOKEN);
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsUnauthenticatedSceneRead() {
        var error = assertThrows(ResponseStatusException.class,
                () -> controller.getScene("start", "char-1", null));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verifyNoInteractions(storyPath, repository);
    }

    @Test
    void acceptedChoicePublishesSnapshotForBothSubscribers() {
        when(repository.findById("start")).thenReturn(Optional.of(new SceneDocument(
                "start", 3, "Start", "A fork", List.of(new Choice(
                        "left", "Go left", "mill", Map.of("courage", 1))), false)));

        var response = controller.choose("start", "left", new SceneController.ChooseRequest("char-1"));

        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals("mill", response.getBody().nextSceneId());
        ArgumentCaptor<Message> messages = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq("scenemanager.events"), eq("player-choice.made"), messages.capture());
        ChoiceMadeEvent published = json.readValue(messages.getValue().getBody(), ChoiceMadeEvent.class);
        assertEquals("char-1", published.payload().characterId());
        assertEquals(3L, published.payload().sceneVersion());
        assertEquals("Go left", published.payload().choiceLabel());
        assertEquals("player-choice.made", published.eventType());
    }

    @Test
    void rejectsChoiceNotInSceneWithoutPublishing() {
        when(repository.findById("start")).thenReturn(Optional.of(new SceneDocument(
                "start", 1, "Start", "A fork", List.of(new Choice("left", "Go left", "mill", Map.of())), false)));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.choose("start", "unknown", new SceneController.ChooseRequest("char-1")));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verifyNoInteractions(rabbit);
    }
}
