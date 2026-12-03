package dk.ek.gruppe2.ttsmanager.unit;

import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import static org.assertj.core.api.Assertions.*;

/**
 * Ports the two TTSP2 cases from the monolith's integration/TTSServiceIT.
 * Text validation is now a unit responsibility of SpeechPolicy, with no character/DB lookup.
 * Original source and commit are recorded in LEGACY_TEST_PORTS.md.
 */
class TTSServiceTest {
    // TTSP2: missing summary and empty summary must both be rejected before synthesis.
    @ParameterizedTest(name = "TTSP2: reject absent/empty summary [{index}]")
    @NullAndEmptySource
    void textToSpeech_ShouldThrowException_WhenSummaryDoesNotExistOrIsEmpty(String summary) {
        var policy = new SpeechPolicy(1000, 5000, "JBFqnCBsd6RMkjVDRZzb", "eleven_turbo_v2_5", "mp3_44100_128");
        assertThatIllegalArgumentException().isThrownBy(() -> policy.specification(summary))
                .withMessage("Invalid speech text");
    }
}
