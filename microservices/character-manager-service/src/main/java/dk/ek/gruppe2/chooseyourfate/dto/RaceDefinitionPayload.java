package dk.ek.gruppe2.chooseyourfate.dto;

public record RaceDefinitionPayload(
        Integer raceId,
        Integer raceVersion,
        String status,
        String name,
        Integer startingChapterId,
        Integer startingSceneId
) {}
