package dk.ek.gruppe2.recapmanager.connection;

import dk.ek.gruppe2.recapmanager.ai.AiTools;
import dk.ek.gruppe2.recapmanager.config.*;
import dk.ek.gruppe2.recapmanager.connection.support.OllamaTestServer;
import dk.ek.gruppe2.recapmanager.dto.*;
import dk.ek.gruppe2.recapmanager.enums.AiRequestType;
import dk.ek.gruppe2.recapmanager.model.SummarySnapshot;
import dk.ek.gruppe2.recapmanager.security.CharacterAuthorizationService;
import dk.ek.gruppe2.recapmanager.service.*;
import dk.ek.gruppe2.recapmanager.storypath.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Proves the test provider works with the real Spring AI adapter and retained AiTools flow. */
@Timeout(20)
class OllamaToolFlowCT {
    @Test void mockedOllamaStagesASummaryThroughActualHttpAndTools() throws Exception {
        try (var ollama = new OllamaTestServer()) {
            var storage = mock(CharacterPathService.class);
            var history = mock(JourneyHistoryClient.class);
            var access = mock(CharacterAuthorizationService.class);
            var saved = SummarySnapshot.empty(1, AiRequestType.PATH_SUMMARY);
            when(storage.load(1, AiRequestType.PATH_SUMMARY)).thenReturn(saved);
            when(history.fetchAfter(1, 0)).thenReturn(new JourneyHistory(1, "test-account", List.of(
                    new JourneyChoice(1, 1, "Village", "Forest", "Entered the forest", "", 1))));
            when(storage.updateCharacterPath(any(), any(), anyLong())).thenAnswer(call ->
                    new CharacterPathResponseDTO(1, 1, ((UpdateCharacterPathRequestDTO)call.getArgument(1)).getSummary()));
            var model = OllamaChatModel.builder().ollamaApi(OllamaApi.builder().baseUrl(ollama.address()).build())
                    .defaultOptions(OllamaChatOptions.builder().model("test-only-model").build()).build();
            var service = new AiService(ChatClient.builder(model), new AiTools(storage, history, access),
                    new AiDeploymentProperties(), new StoryPathProperties());
            var request = new AiRequestDTO();
            request.setCharacterId(1);
            request.setRequestType(AiRequestType.PATH_SUMMARY);
            assertThat(service.handleRequest(request)).isEqualTo(ollama.narrative());
            assertThat(ollama.calls()).isEqualTo(3);
            verify(storage).updateCharacterPath(eq(saved), argThat(update -> update.getSummary().equals(ollama.narrative())), eq(1L));
        }
    }
}
