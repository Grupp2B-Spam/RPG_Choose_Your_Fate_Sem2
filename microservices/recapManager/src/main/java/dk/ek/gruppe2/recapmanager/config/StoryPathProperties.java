package dk.ek.gruppe2.recapmanager.config;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;


@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.storypath")
public class StoryPathProperties {
    @NotBlank private String target = "localhost:9091";
    private boolean plaintext = false;
    @Min(1) @Max(60000) private long deadlineMillis = 3000;
    @Min(1) @Max(1000) private int pageSize = 100;
    @Min(1) @Max(1000) private int maxPages = 100;
    @Min(1) @Max(1000) private int generationBatchSize = 100;
}
