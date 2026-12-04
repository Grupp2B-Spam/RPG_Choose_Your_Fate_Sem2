package dk.ek.gruppe2.ttsmanager.speech;

import dk.ek.gruppe2.ttsmanager.model.SpeechSpec;

@FunctionalInterface
public interface SpeechSynthesizer {
    byte[] synthesize(SpeechSpec specification);
}
