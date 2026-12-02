CREATE TABLE IF NOT EXISTS account_profile (
    account_id BIGINT NOT NULL AUTO_INCREMENT,
    oidc_issuer VARBINARY(512) NOT NULL,
    oidc_subject VARBINARY(255) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    legacy_account_id INT,
    PRIMARY KEY (account_id),
    CONSTRAINT uq_account_identity UNIQUE (oidc_issuer, oidc_subject),
    CONSTRAINT uq_legacy_account UNIQUE (legacy_account_id),
    CONSTRAINT ck_legacy_account_positive CHECK (legacy_account_id > 0)
);
