-- Dummy data for `character-vault`
-- Assumes the tables are empty (IDs are set explicitly).

USE `character-vault`;

START TRANSACTION;

INSERT INTO `race_details` (`id`, `name`, `starting_chapter_id`) VALUES
                                                                     (1, 'Human', 1),
                                                                     (2, 'Elf', 1),
                                                                     (3, 'Dwarf', 2),
                                                                     (4, 'Orc', 2),
                                                                     (5, 'Halfling', 3),
                                                                     (6, 'Gnome', 3);

INSERT INTO `character_avatar`
(`id`, `account_id`, `chapter_id`, `scene_id`, `race_detail_id`, `name`, `flag`) VALUES
                                                                                     (1,  1, 1, 1,  1, 'Aldric',  '{"reputation": 10, "buffs": [], "debuffs": []}'),
                                                                                     (2,  1, 1, 2,  2, 'Sylwen',  '{"reputation": 25, "buffs": ["focused"], "debuffs": []}'),
                                                                                     (3,  2, 2, 3,  3, 'Brom',    '{"reputation": -5, "buffs": [], "debuffs": ["tired"]}'),
                                                                                     (4,  2, 2, 4,  4, 'Grusha',  '{"reputation": 0, "buffs": ["strong"], "debuffs": []}'),
                                                                                     (5,  3, 3, 5,  5, 'Pip',     '{"reputation": 15, "buffs": ["lucky"], "debuffs": []}'),
                                                                                     (6,  3, 3, 6,  6, 'Fizzle',  '{"reputation": 5, "buffs": [], "debuffs": ["confused"]}'),
                                                                                     (7,  4, 1, 1,  1, 'Mira',    '{"reputation": 40, "buffs": ["inspired"], "debuffs": []}'),
                                                                                     (8,  4, 2, 7,  2, 'Thalion', '{"reputation": -20, "buffs": [], "debuffs": ["cursed"]}'),
                                                                                     (9,  5, 3, 8,  3, 'Hilda',   '{"reputation": 30, "buffs": [], "debuffs": []}'),
                                                                                     (10, 5, 4, 10, 4, 'BOB',     '{"reputation": 100, "buffs": ["BOB"], "debuffs": []}');

INSERT INTO `character_details` (`character_id`, `intelligence`, `charisma`, `fashion`) VALUES
                                                                                            (1, 10, 12,  8),
                                                                                            (2, 15, 14, 16),
                                                                                            (3,  9,  7,  5),
                                                                                            (4,  6,  8,  4),
                                                                                            (5, 12, 16, 11),
                                                                                            (6, 18,  9, 13),
                                                                                            (7, 14, 17, 15),
                                                                                            (8, 16, 10, 12),
                                                                                            (9, 11, 13,  9),
                                                                                            (10, 20, 20, 20);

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

INSERT INTO `equipment` (`character_id`, `head`, `chest`, `legs`) VALUES
                                                                      (1,  1,    6,    11),
                                                                      (2,  4,    8,    14),
                                                                      (3,  2,    7,    12),
                                                                      (4,  NULL, 9,    13),
                                                                      (5,  4,    6,    NULL),
                                                                      (6,  3,    8,    11),
                                                                      (7,  1,    9,    13),
                                                                      (8,  NULL, NULL, 14),
                                                                      (9,  2,    10,   15),
                                                                      (10, 5,    10,   15);

INSERT INTO `inventory` (`id`, `character_id`) VALUES
                                                   (1, 1), (2, 2), (3, 3), (4, 4), (5, 5),
                                                   (6, 6), (7, 7), (8, 8), (9, 9), (10, 10);

INSERT INTO `inventory_has_item` (`inventory_id`, `item_id`, `amount`) VALUES
                                                                           (1, 16, 3), (1, 17, 2),
                                                                           (2, 16, 1), (2, 19, 1),
                                                                           (3, 17, 5), (3, 18, 1),
                                                                           (4, 16, 2), (4, 2, 1),
                                                                           (5, 17, 8), (5, 20, 1),
                                                                           (6, 16, 4), (6, 3, 1),
                                                                           (7, 19, 1), (7, 17, 1),
                                                                           (8, 18, 1), (8, 16, 1),
                                                                           (9, 16, 6), (9, 12, 1),
                                                                           (10, 20, 3), (10, 16, 99);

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

-- status values 0, 1 and 2 are placeholders
INSERT INTO `character_has_quest` (`character_id`, `quest_id`, `status`) VALUES
                                                                             (1, 1, 2), (1, 2, 1),
                                                                             (2, 2, 2), (2, 8, 0),
                                                                             (3, 3, 1), (3, 4, 0),
                                                                             (4, 4, 2), (4, 9, 1),
                                                                             (5, 5, 1), (5, 6, 2),
                                                                             (6, 6, 0), (6, 3, 1),
                                                                             (7, 8, 2), (7, 1, 0),
                                                                             (8, 7, 1), (8, 5, 0),
                                                                             (9, 9, 2), (9, 7, 1),
                                                                             (10, 10, 2), (10, 8, 2);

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