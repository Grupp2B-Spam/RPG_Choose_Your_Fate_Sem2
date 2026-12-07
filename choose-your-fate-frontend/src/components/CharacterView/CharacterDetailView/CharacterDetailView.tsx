import { useEffect, useState } from "react";
import type { CharacterDetailViewProps, InventoryLoadoutItem, Item } from "../../../types/general";
import { loadLoadout } from "../../../api/gameApi";

import InventoryView from "./InventoryView/InventoryView";
import EquipmentView from "./EquipmentView/EquipmentView";

import "./CharacterDetailView.css";

export default function CharacterDetailView({ character }: CharacterDetailViewProps) {
  const [inventory, setInventory] = useState<InventoryLoadoutItem[]>([]);
  const [equipment, setEquipment] = useState<(Item | null)[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    async function fetchData() {
      try {
        setLoading(true);
        setError("");

        const loadoutData = await loadLoadout(character.characterId, controller.signal);

        setInventory(loadoutData.itemsInInventory);
        setEquipment(loadoutData.equippedItems);

      } catch (err) {
        if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "Failed to load character details.");
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    if (character?.characterId) {
      fetchData();
    }
    return () => controller.abort();
  }, [character.characterId]);

  if (loading) {
    return <div>Loading character details...</div>;
  }
  if (error) return <p role="alert">{error}</p>;

  return (
    <div
      id="vw-character-details"
      className="cw-container auto-width auto-height margin-top-bot-10 margin-left-5"
    >
        <div id="character-detail-grid" className="character-detail-grid-container-row">
            
            <div id="character-detail-grid-inventory-portrait" className="character-detail-grid-container-column">
                <div id="character-detail-grid-equip" className="border padding-right-20">
                    <EquipmentView equipment={equipment} />
                </div>
                <div id="character-detail-grid-portrait" className="border">
                    
                    <p>Name: {character.characterName}</p>
                    <br />
                    <p>Race: {character.raceName}</p>
                    <br />
                    <p>Current chapter: {character.chapterName ?? character.chapterId}</p>
                    <br />
                    <p>Intelligence: {character.stats.intelligence}</p>
                    <br />
                    <p>Charisma: {character.stats.charisma}</p>
                    <br />
                    <p>Fashion: {character.stats.fashion}</p>
                    <br />
                </div>
            </div>

            <div id="character-detail-grid-inventory" className="border">
                <InventoryView inventory={inventory} />
            </div>
        </div>
    </div>
  );
}
