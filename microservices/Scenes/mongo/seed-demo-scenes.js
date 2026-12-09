// Local Compose seed matching story-content-manager's demo content. Never replace
// an existing projection: later scene-content.updated events remain authoritative.
const sceneData = db.getSiblingDB('scenes').getCollection('scenes');
const definitions = [
  ['1', 'Town Gate', 'Banners snap above the gate. A guard waves travellers through, one at a time.', [
    ['1', 'Show the guard your invitation and step into the festival crowd.', '2'],
    ['2', 'Climb the watchtower to get a better view of the city.', '3']]],
  ['2', 'Market Square', 'Stalls crowd the square. Someone has left muddy footprints leading away north.', [
    ['3', 'Follow the suspicious footprints leading away from the market.', '4'],
    ['6', 'Return to the gate and report what you learned.', '1']]],
  ['3', 'Watchtower', 'From up here the whole city is laid out, and so is the forest beyond it.', [
    ['4', 'Leap down from the tower and cut through the forest trail.', '4']]],
  ['4', 'Forest Path', 'The trees lean close. The path is narrow enough that you walk it alone.', [
    ['5', 'Use the moon key to open the shrine gate.', '5']]],
  ['5', 'Moon Shrine', 'A silver door, shut. The carvings around it are a lock as much as a decoration.', []],
];
for (const [id, title, text, choices] of definitions) {
  sceneData.updateOne({ _id: id }, { $setOnInsert: {
    sceneId: id, version: 1, chapterId: id, status: 'PUBLISHED',
    name: title, description: text, title, text,
    choices: choices.map(([id, text, nextSceneId]) => ({ _id: id, text, nextSceneId, effects: {} })),
    npcIds: id === '1' ? ['1'] : id === '2' ? ['2'] : id === '5' ? ['3'] : [],
    questIds: id === '1' ? ['1'] : id === '2' ? ['2'] : id === '5' ? ['3'] : [],
    deleted: false,
  } }, { upsert: true });
}
