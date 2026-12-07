-- Enable cascading deletion of character details
ALTER TABLE character_details
DROP FOREIGN KEY fk_character_details_character,
    ADD CONSTRAINT fk_character_details_character_cascade
        FOREIGN KEY (character_id)
        REFERENCES character_avatar(id)
        ON DELETE CASCADE;

-- Enable cascading deletion of character quest associations
ALTER TABLE character_has_quest
DROP FOREIGN KEY fk_character_has_quest_character,
    ADD CONSTRAINT fk_character_has_quest_character_cascade
        FOREIGN KEY (character_id)
        REFERENCES character_avatar(id)
        ON DELETE CASCADE;

-- Enable cascading deletion of equipment
ALTER TABLE equipment
DROP FOREIGN KEY fk_equipment_character,
    ADD CONSTRAINT fk_equipment_character_cascade
        FOREIGN KEY (character_id)
        REFERENCES character_avatar(id)
        ON DELETE CASCADE;

-- Enable cascading deletion of inventory contents
ALTER TABLE inventory_has_item
DROP FOREIGN KEY fk_inventory_has_item_inventory,
    ADD CONSTRAINT fk_inventory_has_item_inventory_cascade
        FOREIGN KEY (inventory_id)
        REFERENCES inventory(id)
        ON DELETE CASCADE;

-- Enable cascading deletion of inventories
ALTER TABLE inventory
DROP FOREIGN KEY fk_inventory_character,
    ADD CONSTRAINT fk_inventory_character_cascade
        FOREIGN KEY (character_id)
        REFERENCES character_avatar(id)
        ON DELETE CASCADE;

-- Remove legacy dummy characters
DELETE FROM character_avatar;

-- Replace legacy account ID with Keycloak subject
ALTER TABLE character_avatar
DROP INDEX player_id_idx,
DROP COLUMN account_id,
    ADD COLUMN owner_subject VARCHAR(128)
        CHARACTER SET ascii
        COLLATE ascii_bin
        NOT NULL,
    ADD INDEX idx_owner_subject (owner_subject);