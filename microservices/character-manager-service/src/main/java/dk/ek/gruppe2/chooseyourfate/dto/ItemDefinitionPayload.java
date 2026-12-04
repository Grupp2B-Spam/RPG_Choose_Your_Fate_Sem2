package dk.ek.gruppe2.chooseyourfate.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
public class ItemDefinitionPayload {
    private int itemId;
    private int itemVersion;
    private String status;
    private String type;
    private String slot;
    private Map<String, Integer> requirements;
    private Map<String, Integer> modifiers;

}
