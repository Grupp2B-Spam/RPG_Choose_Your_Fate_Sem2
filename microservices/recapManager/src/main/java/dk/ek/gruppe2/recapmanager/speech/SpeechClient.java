package dk.ek.gruppe2.recapmanager.speech;

@FunctionalInterface
public interface SpeechClient {
    SpeechResponse getOrCreate(SpeechRequest request);
}
