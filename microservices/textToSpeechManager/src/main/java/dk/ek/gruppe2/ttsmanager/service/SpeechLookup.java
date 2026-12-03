package dk.ek.gruppe2.ttsmanager.service;

import dk.ek.gruppe2.ttsmanager.messaging.WorkPublisher;
import dk.ek.gruppe2.ttsmanager.model.SpeechSpec;
import dk.ek.gruppe2.ttsmanager.repository.JobStore;
import dk.ek.gruppe2.ttsmanager.speech.AudioStore;

import java.util.concurrent.TimeUnit;

public final class SpeechLookup {
    public record Result(String status, String audioUrl) {}
    private final JobStore jobs;
    private final SpeechQuery queries;
    private final WorkPublisher publisher;

    public SpeechLookup(JobStore jobs, AudioStore audio, WorkPublisher publisher) {
        this(jobs, new SpeechQuery(jobs, audio), publisher);
    }

    public SpeechLookup(JobStore jobs, SpeechQuery queries, WorkPublisher publisher) {
        this.jobs = jobs; this.queries = queries; this.publisher = publisher;
    }

    public Result getOrCreate(SpeechSpec spec, long waitMillis) {
        var existing = queries.find(spec);
        if (existing.isPresent() && !"PENDING".equals(existing.get().status())) return existing.get();
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
        var job = jobs.ensure(spec);
        if ("READY".equals(job.state())) return ready(spec);
        if ("FAILED".equals(job.state())) return new Result("FAILED", "");
        // QUEUED may be left by a crash before publication. Re-publishing is safe through the lease.
        if ("QUEUED".equals(job.state())) publisher.publish(spec);
        while (System.nanoTime() < until) {
            try { TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(50), until - System.nanoTime())); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); return new Result("PENDING", "");
            }
            job = jobs.get(spec.contentHash());
            if ("READY".equals(job.state())) return ready(spec);
            if ("FAILED".equals(job.state())) return new Result("FAILED", "");
        }
        return new Result("PENDING", "");
    }

    private Result ready(SpeechSpec spec) { return queries.ready(spec); }
}
