CREATE TABLE IF NOT EXISTS character_ownership (
 character_id INT NOT NULL PRIMARY KEY,
 account_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 version BIGINT NOT NULL DEFAULT 0
);
