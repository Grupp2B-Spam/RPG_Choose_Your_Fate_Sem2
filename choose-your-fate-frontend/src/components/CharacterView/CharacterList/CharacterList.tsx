import { useEffect, useState } from "react";
import { loadCharacters } from "../../../api/gameApi";
import type { CharacterView, CharacterListProps } from "../../../types/general";
import CharacterWindow from "./CharacterWindow/CharacterWindow";
import NewCharacterWindow from "./NewCharacterWindow/NewCharacterWindow";

import "./CharacterList.css"

export default function CharacterList({ onSelect, refreshKey }: CharacterListProps) {
  const [characters, setCharacters] = useState<CharacterView[]>([]);
  const [canCreateMoreCharacters, setCanCreateMoreCharacters] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    async function fetchCharacters() {
      try {
        setLoading(true);
        setError("");
        const data = await loadCharacters(controller.signal);
        setCharacters(data.views);
        // The current service has no published limit when this optional value is null.
        // Creation is still authorized and validated by CharacterManager.
        setCanCreateMoreCharacters(data.canCreateMoreCharacters !== false);
      } catch (err) {
        if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "Failed to load characters.");
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    fetchCharacters();
    return () => controller.abort();
  }, [refreshKey]);

  if (loading) {
    return <div>Loading...</div>;
  }
  if (error) return <p role="alert">{error}</p>;

  return (
    <div id="character-list-view">
      {characters.map((character) => (
        <CharacterWindow key={character.characterId} character={character} onSelect={onSelect} />
      ))}
      {canCreateMoreCharacters && (
        <NewCharacterWindow onSelect={onSelect} />
      )}
    </div>
  );
}
