package dk.ek.gruppe2.ttsmanager.service;

import dk.ek.gruppe2.ttsmanager.model.SpeechSpec;
import dk.ek.gruppe2.ttsmanager.repository.JobStore;
import dk.ek.gruppe2.ttsmanager.speech.AudioStore;

import java.util.Optional;

/** CQRS query side: existing job status and fresh download URL, without enqueueing or recovering work. */
public final class SpeechQuery {
    private final JobStore jobs;
    private final AudioStore audio;

    public SpeechQuery(JobStore jobs, AudioStore audio) { this.jobs = jobs; this.audio = audio; }

    public Optional<SpeechLookup.Result> find(SpeechSpec spec) {
        return jobs.find(spec.contentHash()).map(job -> switch (job.state()) {
            case "READY" -> ready(spec);
            case "FAILED" -> new SpeechLookup.Result("FAILED", "");
            default -> new SpeechLookup.Result("PENDING", "");
        });
    }

    public SpeechLookup.Result ready(SpeechSpec spec) {
        return new SpeechLookup.Result("READY", audio.downloadUrl(SpeechProcessor.objectKey(spec)));
    }
}
