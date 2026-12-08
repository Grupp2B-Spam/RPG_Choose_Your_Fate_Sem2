-- A character can belong to a deletion that has been requested but not carried out.
--
-- deletion_state is what reads filter on; deletion_saga_id is what makes the flag a lock
-- rather than a flag. Only the saga that set it may clear it or act on the row, so two
-- deletions cannot take each other's characters and a retry cannot widen what it touches.
--
-- The child tables need no column of their own: every one of them already cascades from
-- character_avatar, and a character that is invisible takes its details, inventory,
-- equipment and quests out of sight with it.

ALTER TABLE character_avatar
    ADD COLUMN deletion_state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN deletion_saga_id CHAR(36) NULL,
    ADD INDEX idx_character_avatar_deletion_saga (deletion_saga_id);
