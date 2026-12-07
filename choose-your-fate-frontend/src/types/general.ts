export type User = {
  username: string;
};

export type Scene = {
  id: string | number;
  dialog: string[];
  img: string;
  choices: Choice[];
};

export type Choice = {
    id: string | number
    name: string
    destination_id: string | number
};

export type Character = {
  id: number | "new-char";
  ownerSubject?: string;
  chapterId: number | "";
  sceneId: number | "";
  raceDetailsId: number | "";
  name: string;
  flag: string;
};

export type CharacterStats = {
  intelligence: number;
  charisma: number;
  fashion: number;
};

export type CharacterView = {
  characterId: number;
  characterName: string;
  chapterId: number;
  chapterName: string | null;
  raceDetailsId: number;
  raceName: string;
  stats: CharacterStats;
};

export type CharacterViewResponse = {
  views: CharacterView[];
  canCreateMoreCharacters: boolean | null;
};

export type SelectedCharacter = Character | CharacterView;

export type Props = {
  character: Character;
};

export type CharacterWindowProps = {
  character: CharacterView;
  onSelect: (character: CharacterView) => void;
};

export type NewCharacterWindowProps = {
  onSelect: (createNew: SelectedCharacter) => void;
};

export type CharacterListProps = {
  onSelect: (character: SelectedCharacter) => void;
  refreshKey?: number;
}

export type NewCharacterViewProps = {
  character: Character;
  onCharacterCreated: () => void;
};

export type CharacterDetailViewProps = {
  character: CharacterView;
};

export type CharacterPathStoryProps = {
  character: CharacterView;
};

export type RecapResponse = {
  response: string;
  audioStatus: "NOT_REQUESTED" | "NO_TEXT" | "READY" | "PENDING" | "FAILED" | "UNAVAILABLE";
  audioUrl: string | null;
  contentHash: string | null;
};

export type SceneResponse = {
  id: string;
  version: number;
  title: string | null;
  text: string;
  choices: ChoiceResponse[];
};

export type ChoiceResponse = {
  id: string;
  text: string;
  nextSceneId: string | null;
  effects: Record<string, unknown>;
};

export type NextScene = {
  id: string;
  title: string | null;
};

export type ChoiceReceipt = {
  eventId: string;
  nextSceneId: string | null;
};

export type InventoryItem = {
  id: string;
  name: string;
};

export type EquipmentItem = {
  id: string;
  name: string;
};

export type Item = {
  id: number;
  name: string;
  description: string;
  type: string;
};

export type InventoryLoadoutItem = {
  inventoryId: number;
  amount: number;
  item: Item;
};

export type Loadout = {
  inventoryId: number;
  equippedItems: (Item | null)[];
  itemsInInventory: InventoryLoadoutItem[];
};

export type Racedetails = {
  id: number;
  name: string;
};
