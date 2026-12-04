package dk.ek.gruppe2.recapmanager.speech;

public record SpeechResponse(String contentHash, SpeechStatus status, String audioUrl) {
    public String getContentHash() { return contentHash; }
    public SpeechStatus getStatus() { return status; }
    public String getAudioUrl() { return audioUrl; }
}
