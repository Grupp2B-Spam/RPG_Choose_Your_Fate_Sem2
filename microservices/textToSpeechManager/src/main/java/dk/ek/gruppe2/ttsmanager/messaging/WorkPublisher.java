package dk.ek.gruppe2.ttsmanager.messaging;

import dk.ek.gruppe2.ttsmanager.model.SpeechSpec;

@FunctionalInterface
public interface WorkPublisher { void publish(SpeechSpec spec); }
