-- Dummy data for `character-vault`
-- Assumes the tables are empty (IDs are set explicitly).

USE `character-vault`;

START TRANSACTION;

INSERT INTO `race_details`
(`id`, `name`, `starting_chapter_id`, `starting_scene_id`)
VALUES
    (1, 'Human',    1, 1),
    (2, 'Elf',      1, 1),
    (3, 'Dwarf',    2, 3),
    (4, 'Orc',      2, 3),
    (5, 'Halfling', 3, 5),
    (6, 'Gnome',    3, 5);

INSERT INTO `item` (`id`, `name`, `description`, `type`, `slot`) VALUES
                                                             (1,  'Leather Cap',      'A simple cap of worn leather.',          'EQUIPMENT', 'HEAD'),
                                                             (2,  'Iron Helm',        'Heavy, dented and dependable.',          'EQUIPMENT', 'HEAD'),
                                                             (3,  'Wizard Hat',       'Pointed and slightly singed.',           'EQUIPMENT', 'HEAD'),
                                                             (4,  'Feathered Hat',    'Very fashionable, barely protective.',   'EQUIPMENT', 'HEAD'),
                                                             (5,  'Crown of BOB',     'BOB rules them all.',                    'EQUIPMENT', 'HEAD'),
                                                             (6,  'Linen Shirt',      'Light and breathable.',                  'EQUIPMENT', 'CHEST'),
                                                             (7,  'Chainmail Vest',   'Rings of steel linked by hand.',         'EQUIPMENT', 'CHEST'),
                                                             (8,  'Velvet Robe',      'Soft, deep purple fabric.',              'EQUIPMENT', 'CHEST'),
                                                             (9,  'Leather Jerkin',   'Flexible protection for travellers.',    'EQUIPMENT', 'CHEST'),
                                                             (10, 'Plate Armour',     'Shiny and loud.',                        'EQUIPMENT', 'CHEST'),
                                                             (11, 'Cloth Trousers',   'Patched at both knees.',                 'EQUIPMENT', 'LEGS'),
                                                             (12, 'Iron Greaves',     'Protects the shins.',                    'EQUIPMENT', 'LEGS'),
                                                             (13, 'Leather Leggings', 'Quiet when sneaking.',                   'EQUIPMENT', 'LEGS'),
                                                             (14, 'Silk Pantaloons',  'Turns heads at court.',                  'EQUIPMENT', 'LEGS'),
                                                             (15, 'Steel Legplates',  'Sturdy plates for the front line.',      'EQUIPMENT', 'LEGS'),
                                                             (16, 'Health Potion',    'Restores a bit of vigour.',              'CONSUMABLE', NULL),
                                                             (17, 'Loaf of Bread',    'Only slightly stale.',                   'CONSUMABLE', NULL),
                                                             (18, 'Rusty Key',        'Opens something, somewhere.',            'QUEST', NULL),
                                                             (19, 'Ancient Map',      'Half of the ink has faded.',             'QUEST', NULL),
                                                             (20, 'Moon Gem',         'Glows faintly after dusk.',              'QUEST', NULL);


INSERT INTO `quest` (`id`, `scene_id`, `description`) VALUES
                                                          (1,  1,  'Find the rusty key hidden in the village well.'),
                                                          (2,  2,  'Deliver bread to the hungry gate guard.'),
                                                          (3,  3,  'Recover the ancient map from the abandoned mine.'),
                                                          (4,  4,  'Settle the dispute between the two blacksmiths.'),
                                                          (5,  5,  'Retrieve the moon gem from the forest shrine.'),
                                                          (6,  6,  'Brew a health potion for the sick miller.'),
                                                          (7,  7,  'Break the curse on the old watchtower.'),
                                                          (8,  8,  'Win the fashion contest at the royal court.'),
                                                          (9,  9,  'Escort the merchant across the mountain pass.'),
                                                          (10, 10, 'Earn an audience with BOB.');

INSERT INTO `quest_has_item` (`quest_id`, `item_id`) VALUES
                                                         (1, 18),
                                                         (2, 17),
                                                         (3, 19),
                                                         (4, 2),
                                                         (5, 20),
                                                         (6, 16),
                                                         (7, 3),
                                                         (8, 4), (8, 14),
                                                         (9, 12),
                                                         (10, 5);

COMMIT;