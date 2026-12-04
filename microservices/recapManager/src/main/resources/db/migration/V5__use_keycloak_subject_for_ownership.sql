-- Numeric AccountManager IDs cannot be converted into Keycloak subjects.
-- Preserve character rows; refresh their unknown subject from the next authorized StoryPath read.
ALTER TABLE character_ownership ADD COLUMN owner_subject VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL;
ALTER TABLE character_ownership DROP COLUMN account_id;
