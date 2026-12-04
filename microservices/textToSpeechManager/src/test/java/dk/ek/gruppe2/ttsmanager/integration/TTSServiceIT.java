package dk.ek.gruppe2.ttsmanager.integration;

import dk.ek.gruppe2.ttsmanager.model.SpeechSpec;
import dk.ek.gruppe2.ttsmanager.service.SpeechProcessor;
import dk.ek.gruppe2.ttsmanager.support.WorkflowFixture;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/**
 * Ports TTSP3, TTSP5 and TTSP6 from the monolith's integration/TTSServiceIT.
 * Preserve their generation/reuse/refresh scenarios, using content identity and
 * metadata instead of character-owned blobs and summary timestamps.
 * Database/services are real; provider and object-store boundaries are test substitutes.
 * See LEGACY_TEST_PORTS.md for exact source names and changes.
 */
class TTSServiceIT {
    // TTSP3: summary exists, audio does not -> generate and persist the returned bytes.
    @Test void textToSpeech_ShouldGenerateAndStoreAudio_WhenSummaryExistsAndAudioDoesNotExist() {
        var f = new WorkflowFixture();
        assertThat(f.lookup.getOrCreate(f.spec, 0).status()).isEqualTo("PENDING");
        assertThat(f.audio.objects).isEmpty();
        Instant queuedAt = updatedAt(f, f.spec);
        f.clock.advance(Duration.ofSeconds(1));

        f.processor.generate(f.spec);

        assertThat(f.lookup.getOrCreate(f.spec, 0).status()).isEqualTo("READY");
        assertThat(f.jobs.get(f.spec.contentHash()).state()).isEqualTo("READY");
        assertThat(f.audio.objects.get(SpeechProcessor.objectKey(f.spec))).containsExactly(1, 2, 3);
        assertThat(updatedAt(f, f.spec)).isAfter(queuedAt).isEqualTo(f.clock.instant());
        assertThat(f.providerCalls).hasValue(1);
    }

    // TTSP5: existing up-to-date audio -> reuse it without changing generation metadata.
    // Also retains the existing microservice assertions about duplicate work and fresh signed URLs.
    @Test void textToSpeech_ShouldReuseAudio_WhenAudioIsCurrentForTheSummary() {
        var f = new WorkflowFixture();
        f.processor.generate(f.spec);
        Instant generatedAt = updatedAt(f, f.spec);
        f.clock.advance(Duration.ofSeconds(1));

        f.processor.generate(f.spec);
        var first = f.lookup.getOrCreate(f.spec, 0);
        var second = f.lookup.getOrCreate(f.spec, 0);

        assertThat(f.providerCalls).hasValue(1);
        assertThat(f.audio.objects).hasSize(1);
        assertThat(f.audio.objects.get(SpeechProcessor.objectKey(f.spec))).containsExactly(1, 2, 3);
        assertThat(first.status()).isEqualTo("READY");
        assertThat(second.status()).isEqualTo("READY");
        assertThat(first.audioUrl()).isNotEqualTo(second.audioUrl());
        assertThat(f.publications).isEmpty();
        assertThat(f.jobs.get(f.spec.contentHash()).attempts()).isEqualTo(1);
        assertThat(updatedAt(f, f.spec)).isEqualTo(generatedAt);
    }

    // TTSP6: summary changed after old audio -> produce different audio for the new text.
    // The new content-addressed store preserves the old object instead of overwriting it.
    @Test void textToSpeech_ShouldGenerateNewAudio_WhenSummaryChanges() {
        var f = new WorkflowFixture();
        f.processor.generate(f.spec);
        Instant originalGeneratedAt = updatedAt(f, f.spec);
        f.clock.advance(Duration.ofSeconds(1));
        var updated = f.policy.specification("An updated journey summary");
        var processor = new SpeechProcessor(f.jobs, f.audio, requested -> {
            f.providerCalls.incrementAndGet();
            assertThat(requested.text()).isEqualTo(updated.text());
            return new byte[]{4, 5, 6};
        });

        processor.generate(updated);

        assertThat(updated.contentHash()).isNotEqualTo(f.spec.contentHash());
        assertThat(f.lookup.getOrCreate(updated, 0).status()).isEqualTo("READY");
        assertThat(f.audio.objects).hasSize(2);
        assertThat(f.audio.objects.get(SpeechProcessor.objectKey(updated))).containsExactly(4, 5, 6);
        assertThat(f.audio.objects.get(SpeechProcessor.objectKey(f.spec))).containsExactly(1, 2, 3);
        assertThat(updatedAt(f, updated)).isAfter(originalGeneratedAt).isEqualTo(f.clock.instant());
        assertThat(updatedAt(f, f.spec)).isEqualTo(originalGeneratedAt);
        assertThat(f.providerCalls).hasValue(2);
    }

    private Instant updatedAt(WorkflowFixture f, SpeechSpec spec) {
        return f.jdbc.queryForObject("SELECT updated_at FROM speech_job WHERE content_hash=?",
                (row, index) -> row.getTimestamp(1).toInstant(), spec.contentHash());
    }
}
