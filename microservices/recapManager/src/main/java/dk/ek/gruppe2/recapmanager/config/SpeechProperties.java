package dk.ek.gruppe2.recapmanager.config;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@ConfigurationProperties("app.speech")
public class SpeechProperties {
    @NotBlank private String target = "localhost:9093";
    private boolean plaintext;
    @Min(1) @Max(60000) private long waitMillis = 5000;
    @Min(1) @Max(60000) private long deadlineGraceMillis = 1000;
}
