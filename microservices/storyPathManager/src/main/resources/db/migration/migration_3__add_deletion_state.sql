-- StoryPathManager's part in the account deletion saga.
--
-- The lock goes on character_journey, which is the one row per character that everything
-- else hangs off: player_choice has a foreign key to it, and character_owner shares its
-- key. Marking the counter row therefore marks the whole history.
--
-- There is no owner column to key this on. character_owner carries an issuer and subject
-- as well as a pre-Keycloak numeric account_id, and no production code writes either, so
-- a mark keyed on the account would match nothing and report success. The saga passes
-- character ids instead, learned from CharacterManager.

ALTER TABLE character_journey
    ADD COLUMN deletion_state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN deletion_saga_id CHAR(36) NULL,
    ADD INDEX idx_character_journey_deletion_saga (deletion_saga_id);
