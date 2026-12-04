package dk.ek.gruppe2.recapmanager.speech;

import dk.ek.gruppe2.recapmanager.config.SpeechProperties;

/** Request narration without choosing the speech service's synthesis settings or cache identity. */
public final class SpeechContent {
    private SpeechContent() {}

    public static SpeechRequest request(String text, SpeechProperties properties) {
        return new SpeechRequest(text, properties.getWaitMillis());
    }
}
