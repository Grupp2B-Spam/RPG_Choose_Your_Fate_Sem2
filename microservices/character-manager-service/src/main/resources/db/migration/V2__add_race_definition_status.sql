ALTER TABLE race_details
    ADD COLUMN status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE race_details
    ADD CONSTRAINT ck_race_status
        CHECK (status IN ('ACTIVE', 'RETIRED'));