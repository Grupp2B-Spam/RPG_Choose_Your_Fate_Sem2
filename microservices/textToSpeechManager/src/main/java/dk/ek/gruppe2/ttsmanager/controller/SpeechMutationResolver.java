package dk.ek.gruppe2.ttsmanager.controller;

import dk.ek.gruppe2.ttsmanager.model.SpeechPolicy;
import dk.ek.gruppe2.ttsmanager.service.SpeechLookup;

/** Resolves the mutation using TTS-owned settings and the existing job workflow. */
public final class SpeechMutationResolver {
    private final SpeechLookup lookup;
    private final SpeechPolicy policy;

    public SpeechMutationResolver(SpeechLookup lookup, SpeechPolicy policy) {
        this.lookup = lookup;
        this.policy = policy;
    }

    public SpeechPayload getOrCreateSpeech(String text, int waitMillis) {
        var specification = policy.specification(text);
        policy.validateWait(waitMillis);
        var result = lookup.getOrCreate(specification, waitMillis);
        return new SpeechPayload(specification.contentHash(), result.status(), result.audioUrl());
    }

    public record SpeechPayload(String contentHash, String status, String audioUrl) {}
}
