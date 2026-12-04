-- Manual development seed for RecapManager's existing recap vault.
-- Run in a MySQL client connected to the recap vault (localhost:3307 with Compose).
-- Start RecapManager once first: Flyway applies V1-V4 and records schema history.
-- Do not run migration files manually or modify flyway_schema_history to seed data.
-- This file is NOT run automatically by Spring or Docker initialization.
-- Stop RecapManager while seeding so requests cannot race with these inserts.
--
-- Seeds all three recap-owned tables with related development data:
-- character_path, character_ownership and recap_event_outbox.
-- Raw choices belong to StoryPathManager; generated audio belongs to TTS/MinIO.
-- Existing narrative and ownership rows are left unchanged when rerunning.
-- These demonstration character IDs do not create characters in another service.
-- Normal HTTP requests still require a matching owner/history response from StoryPath.
-- Outbox messages WILL be published by RecapManager and can cause real TTS generation.
-- Rerunning can requeue already published messages; TTS reuses cached audio for the
-- same text/settings. This script neither calls providers nor manufactures audio.

USE `recap-vault`;

-- Example AccountManager ID, not a legacy account ID or Keycloak subject.
-- Change this to your saved AccountManager ID before first seeding ownership.
-- No real account is created or authenticated by this SQL script.
SET @demo_account_id = '1';

START TRANSACTION;

INSERT INTO `character_path` (
    `character_id`, `request_type`, `last_processed_sequence`, `version`,
    `summary`, `summary_updated_at`
)
SELECT
    demo.character_id, demo.request_type, demo.last_processed_sequence, 0,
    demo.summary, CURRENT_TIMESTAMP
FROM (
    SELECT
        900001 AS character_id,
        'PATH_SUMMARY' AS request_type,
        3 AS last_processed_sequence,
        'The adventurer left the village at dawn and followed the forest road. Along the way, they helped a wounded merchant and recovered a stolen map. The map revealed a hidden entrance beneath the ruined watchtower.' AS summary
    UNION ALL
    SELECT
        900001, 'CHARACTER_RECAP', 3,
        'You left your village at dawn and ventured into the forest. After helping a wounded merchant, you recovered a stolen map. Its markings led you to a hidden entrance beneath the ruined watchtower.'
    UNION ALL
    SELECT
        900002, 'PATH_SUMMARY', 2,
        'The traveller reached the mountain pass before the storm. Rather than confront the guards, they negotiated safe passage and delivered supplies to the isolated settlement.'
    UNION ALL
    SELECT
        900002, 'CHARACTER_RECAP', 2,
        'You reached the mountain pass as storm clouds gathered. By negotiating with the guards, you secured safe passage and brought much-needed supplies to the isolated settlement.'
) AS demo
LEFT JOIN `character_path` AS existing
    ON existing.character_id = demo.character_id
    AND existing.request_type = demo.request_type
WHERE existing.id IS NULL;

-- Attach both previously seeded demonstration characters to the chosen account.
-- This does not overwrite ownership already supplied by StoryPathManager.
INSERT INTO `character_ownership` (`character_id`, `account_id`, `version`)
SELECT DISTINCT saved.character_id, @demo_account_id, 0
FROM `character_path` AS saved
LEFT JOIN `character_ownership` AS existing
    ON existing.character_id = saved.character_id
WHERE saved.character_id IN (900001, 900002)
    AND existing.character_id IS NULL;

-- Queue one RecapGenerated v2 event per PATH_SUMMARY, matching the real publisher.
-- Read text/checkpoint/version from the saved row, including when it was seeded
-- earlier, rather than duplicate narrative text in the event definition.
-- The deterministic event ID identifies this seeded narrative version/content.
INSERT INTO `recap_event_outbox` (
    `id`, `payload`, `created_at`, `next_attempt_at`, `attempts`, `version`
)
SELECT
    seeded.event_id,
    JSON_OBJECT(
        'eventId', seeded.event_id,
        'eventType', 'RecapGenerated',
        'eventVersion', 2,
        'occurredAt', DATE_FORMAT(UTC_TIMESTAMP(6), '%Y-%m-%dT%H:%i:%s.%fZ'),
        'characterId', seeded.character_id,
        'requestType', seeded.request_type,
        'throughSequence', seeded.last_processed_sequence,
        'summaryVersion', seeded.summary_version,
        'text', seeded.summary
    ),
    CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0, 0
FROM (
    SELECT identified.*,
        CONCAT(
            SUBSTRING(identified.event_hash, 1, 8), '-',
            SUBSTRING(identified.event_hash, 9, 4), '-',
            SUBSTRING(identified.event_hash, 13, 4), '-',
            SUBSTRING(identified.event_hash, 17, 4), '-',
            SUBSTRING(identified.event_hash, 21, 12)
        ) AS event_id
    FROM (
        SELECT saved.character_id, saved.request_type, saved.last_processed_sequence,
            saved.version AS summary_version, saved.summary,
            MD5(CONCAT('recap-demo-seed:', saved.character_id, ':', saved.request_type,
                ':', saved.version, ':', saved.last_processed_sequence, ':', saved.summary)) AS event_hash
        FROM `character_path` AS saved
        WHERE saved.character_id IN (900001, 900002)
            AND saved.request_type = 'PATH_SUMMARY'
            AND saved.summary IS NOT NULL AND CHAR_LENGTH(TRIM(saved.summary)) > 0
    ) AS identified
) AS seeded
LEFT JOIN `recap_event_outbox` AS existing ON existing.id = seeded.event_id
WHERE existing.id IS NULL;

COMMIT;

-- Confirm narratives, ownership and pending publication. Audio lives in TTS/MinIO.
SELECT `character_id`, `request_type`, `last_processed_sequence`, `summary`
FROM `character_path`
WHERE `character_id` IN (900001, 900002)
ORDER BY `character_id`, `request_type`;

SELECT `character_id`, `account_id`, `version`
FROM `character_ownership`
WHERE `character_id` IN (900001, 900002)
ORDER BY `character_id`;

SELECT `id`, `payload`, `attempts`, `next_attempt_at`
FROM `recap_event_outbox`
WHERE JSON_UNQUOTE(JSON_EXTRACT(`payload`, '$.characterId')) IN ('900001', '900002')
ORDER BY `created_at`, `id`;
