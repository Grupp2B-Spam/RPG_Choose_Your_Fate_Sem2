package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Everything about the saga's timing is configuration, not a constant.
 *
 * <p>The grace period above all: thirty days is the number the feature is for, and thirty
 * seconds is the only way the second phase can be shown to anyone. A hard-coded month
 * means phase 2 exists in the code and nowhere else.
 */
@Component
@ConfigurationProperties(prefix = "app.deletion")
public class DeletionProperties {

    /** How long a marked account waits before it is purged. Seconds for a demonstration. */
    private Duration gracePeriod = Duration.ofDays(30);

    /** How long one participant call may take before the step counts as failed. */
    private Duration stepTimeout = Duration.ofSeconds(5);

    /**
     * How long a saga may sit in a mid-flight state before the sweep assumes the process
     * driving it is gone and compensates on its behalf.
     */
    private Duration stallTimeout = Duration.ofMinutes(2);

    /** Phase 2 retries this many times before giving up loudly. */
    private int maxPurgeAttempts = 5;

    /** How many sagas one sweep handles, so a backlog cannot monopolise the scheduler. */
    private int batchSize = 20;

    // The participants. Defaults are the ports compose publishes on the host, so a
    // service started from an IDE talks to the containers without extra configuration.

    private String characterManagerUri = "http://localhost:8010";

    private String storyPathManagerUri = "http://localhost:8091";

    private String recapManagerUri = "http://localhost:8090";

    public String getCharacterManagerUri() {
        return characterManagerUri;
    }

    public void setCharacterManagerUri(String characterManagerUri) {
        this.characterManagerUri = characterManagerUri;
    }

    public String getStoryPathManagerUri() {
        return storyPathManagerUri;
    }

    public void setStoryPathManagerUri(String storyPathManagerUri) {
        this.storyPathManagerUri = storyPathManagerUri;
    }

    public String getRecapManagerUri() {
        return recapManagerUri;
    }

    public void setRecapManagerUri(String recapManagerUri) {
        this.recapManagerUri = recapManagerUri;
    }

    public Duration getGracePeriod() {
        return gracePeriod;
    }

    public void setGracePeriod(Duration gracePeriod) {
        this.gracePeriod = gracePeriod;
    }

    public Duration getStepTimeout() {
        return stepTimeout;
    }

    public void setStepTimeout(Duration stepTimeout) {
        this.stepTimeout = stepTimeout;
    }

    public Duration getStallTimeout() {
        return stallTimeout;
    }

    public void setStallTimeout(Duration stallTimeout) {
        this.stallTimeout = stallTimeout;
    }

    public int getMaxPurgeAttempts() {
        return maxPurgeAttempts;
    }

    public void setMaxPurgeAttempts(int maxPurgeAttempts) {
        this.maxPurgeAttempts = maxPurgeAttempts;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }
}
