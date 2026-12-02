package dk.ek.gruppe2.chooseyourfate.handlers;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
public class RabbitEvent<T> {
    private String eventId;
    private String eventType;
    private Instant occurredAt;
    private int schemaVersion;
    private T payload;

    // Getters and setters
}