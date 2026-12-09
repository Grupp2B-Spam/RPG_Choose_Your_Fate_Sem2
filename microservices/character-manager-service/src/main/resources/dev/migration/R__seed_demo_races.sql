-- Local Compose demo data, matching story-content-manager's seeded race definitions.
-- Keep existing definitions: subsequent events remain authoritative.
INSERT IGNORE INTO race_details (id, name, starting_chapter_id, starting_scene_id, race_version, status)
VALUES
    (1, 'Bobs', 3, 3, 1, 'ACTIVE'),
    (2, 'Bobiticus laviticus', 3, 3, 1, 'ACTIVE'),
    (3, 'smalls', 4, 4, 1, 'ACTIVE'),
    (4, 'TALLS', 5, 5, 1, 'ACTIVE'),
    (5, 'MeDiUmS', 2, 2, 1, 'ACTIVE');
