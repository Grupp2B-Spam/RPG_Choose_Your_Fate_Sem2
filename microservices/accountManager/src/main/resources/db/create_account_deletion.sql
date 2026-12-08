-- The orchestrator's own state. A saga that is not written down is a saga that forgets
-- what it marked the moment the process restarts, so every transition commits here before
-- the next participant is called.

CREATE TABLE IF NOT EXISTS account_deletion (
    saga_id CHAR(36) NOT NULL,
    oidc_issuer VARBINARY(512) NOT NULL,
    oidc_subject VARBINARY(255) NOT NULL,
    account_id BIGINT NOT NULL,
    legacy_account_id INT NULL,
    scope VARCHAR(16) NOT NULL,
    -- Set only for a character-scoped saga; the account scope covers every character.
    character_id INT NULL,
    state VARCHAR(32) NOT NULL,
    requested_at DATETIME(3) NOT NULL,
    state_changed_at DATETIME(3) NOT NULL,
    -- When phase 2 may start. NULL until phase 1 has marked every participant.
    purge_due_at DATETIME(3) NULL,
    -- SHA-256 of the cancellation token. The token itself is shown once and never stored.
    cancel_token_hash VARBINARY(32) NULL,
    purge_attempts INT NOT NULL DEFAULT 0,
    failure_reason VARCHAR(500) NULL,
    PRIMARY KEY (saga_id),
    KEY idx_account_deletion_state (state, purge_due_at),
    KEY idx_account_deletion_identity (account_id)
);

-- One row per participant per saga: what the orchestrator believes that participant did.
-- Compensation reads this rather than guessing, so a step that never ran is never undone.
CREATE TABLE IF NOT EXISTS account_deletion_step (
    saga_id CHAR(36) NOT NULL,
    participant VARCHAR(32) NOT NULL,
    state VARCHAR(16) NOT NULL,
    changed_at DATETIME(3) NOT NULL,
    detail VARCHAR(500) NULL,
    PRIMARY KEY (saga_id, participant)
);

-- The character ids CharacterManager reported marking. StoryPathManager and RecapManager
-- are keyed by character, not by subject, so this is their input and it has to survive a
-- restart between phase 1 and phase 2.
CREATE TABLE IF NOT EXISTS account_deletion_character (
    saga_id CHAR(36) NOT NULL,
    character_id INT NOT NULL,
    PRIMARY KEY (saga_id, character_id)
);

-- The receipt. Written after the personal data is gone, and carrying none of it: the
-- surrogate account id, which now points at nothing, the saga that removed it, and when.
-- A deleted row proves nothing; this is what proves the deletion happened.
CREATE TABLE IF NOT EXISTS account_deletion_receipt (
    saga_id CHAR(36) NOT NULL,
    account_id BIGINT NOT NULL,
    scope VARCHAR(16) NOT NULL,
    character_id INT NULL,
    requested_at DATETIME(3) NOT NULL,
    completed_at DATETIME(3) NOT NULL,
    participants VARCHAR(255) NOT NULL,
    PRIMARY KEY (saga_id)
);
