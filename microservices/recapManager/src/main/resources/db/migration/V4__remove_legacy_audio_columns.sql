-- Flyway V4: audio storage belongs exclusively to TTS, not the recap vault.
-- Runs after V1-V3 and is recorded once in flyway_schema_history.
-- This permanently removes any legacy audio bytes/timestamps from this table.
-- Saved narratives, checkpoints, ownership, outbox records and TTS/MinIO are unchanged.
-- Operate on the configured datasource's schema, including when its name differs
-- from the local recap-vault name. The original initialization SQL is unchanged.

-- Include the legacy Java-style column spelling as well as the SQL spelling.
-- Inspect the existing columns because a development vault may have been cleaned
-- manually before Flyway was introduced.
SET @legacy_audio_columns = (
    SELECT GROUP_CONCAT(CONCAT('DROP COLUMN `', COLUMN_NAME, '`')
        ORDER BY ORDINAL_POSITION SEPARATOR ', ')
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'character_path'
        AND COLUMN_NAME IN ('audio_blob', 'audioBlob', 'audio_blob_updated_at')
);

SET @cleanup_sql = IF(@legacy_audio_columns IS NULL,
    'SELECT ''No legacy audio columns remain'' AS result',
    CONCAT('ALTER TABLE `character_path` ', @legacy_audio_columns));

PREPARE cleanup_audio FROM @cleanup_sql;
EXECUTE cleanup_audio;
DEALLOCATE PREPARE cleanup_audio;
