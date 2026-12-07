CREATE TABLE character_journey (
    character_id VARCHAR(255) PRIMARY KEY,
    last_sequence BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE character_owner (
    character_id VARCHAR(255) PRIMARY KEY,
    issuer VARCHAR(1024) NOT NULL,
    subject VARCHAR(255) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE player_choice (
    character_id VARCHAR(255) NOT NULL,
    sequence_no BIGINT NOT NULL,
    event_id CHAR(36) NOT NULL,
    occurred_at VARCHAR(40) NOT NULL,
    scene_id VARCHAR(255) NOT NULL,
    scene_version BIGINT NOT NULL,
    choice_id VARCHAR(255) NOT NULL,
    choice_label MEDIUMTEXT NOT NULL,
    beat MEDIUMTEXT NOT NULL,
    destination_scene_id VARCHAR(255),
    PRIMARY KEY (character_id, sequence_no),
    CONSTRAINT player_choice_event_id UNIQUE (event_id),
    CONSTRAINT player_choice_journey FOREIGN KEY (character_id) REFERENCES character_journey(character_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
