-- RecapManager's part in the account deletion saga.
--
-- Both tables are flagged, because neither alone covers the data. character_ownership
-- maps a character to a Keycloak subject and is the only row here keyed by owner;
-- character_path holds the generated recap itself, keyed by character. A character can
-- have a path with no ownership row, so flagging only the owner table would leave the
-- recap behind.
--
-- deletion_saga_id is what makes the flag a lock rather than a flag: only the saga that
-- set it may clear the row or delete it.

ALTER TABLE character_ownership
    ADD COLUMN deletion_state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN deletion_saga_id CHAR(36) NULL,
    ADD INDEX idx_character_ownership_deletion_saga (deletion_saga_id);

ALTER TABLE character_path
    ADD COLUMN deletion_state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN deletion_saga_id CHAR(36) NULL,
    ADD INDEX idx_character_path_deletion_saga (deletion_saga_id);
