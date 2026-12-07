ALTER TABLE character_owner
    MODIFY issuer VARCHAR(1024) NULL,
    MODIFY subject VARCHAR(255) NULL,
    ADD account_id BIGINT NULL,
    ADD CONSTRAINT character_owner_account_positive CHECK (account_id IS NULL OR account_id > 0),
    ADD CONSTRAINT character_owner_identity CHECK (
        (issuer IS NOT NULL AND subject IS NOT NULL)
        OR (issuer IS NULL AND subject IS NULL AND account_id IS NOT NULL)
    );
