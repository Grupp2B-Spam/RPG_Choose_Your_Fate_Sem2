-- Historical table definition, without the Docker initializer's schema selection.
-- IF NOT EXISTS permits adoption of vaults created before Flyway was introduced.
CREATE TABLE IF NOT EXISTS `character_path` (
    `id` INT NOT NULL AUTO_INCREMENT,
    `character_id` INT NOT NULL,
    `request_type` VARCHAR(30) NOT NULL DEFAULT 'PATH_SUMMARY',
    `last_processed_sequence` BIGINT NOT NULL DEFAULT 0,
    `version` BIGINT NOT NULL DEFAULT 0,
    `summary` LONGTEXT NULL DEFAULT NULL,
    `audio_blob` MEDIUMBLOB NULL,
    `summary_updated_at` DATETIME NULL DEFAULT NULL,
    `audio_blob_updated_at` DATETIME NULL DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_character_path_format` (`character_id`, `request_type`)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb3;
