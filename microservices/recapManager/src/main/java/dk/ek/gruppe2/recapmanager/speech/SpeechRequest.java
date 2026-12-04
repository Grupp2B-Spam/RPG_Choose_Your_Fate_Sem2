package dk.ek.gruppe2.recapmanager.speech;

public record SpeechRequest(String text, long waitMillis) {
    public String getText() { return text; }
    public long getWaitMillis() { return waitMillis; }
}
