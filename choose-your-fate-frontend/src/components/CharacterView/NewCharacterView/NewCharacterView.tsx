import { useEffect, useState } from "react";
import type { NewCharacterViewProps, Racedetails } from "../../../types/general";
import { createCharacter, loadRaces } from "../../../api/gameApi";

import "./NewCharacterView.css";
import React from "react";

export default function NewCharacterView({ character, onCharacterCreated }: NewCharacterViewProps) {
  const [raceDetails, setraceDetails] = useState<Racedetails[]>([]);
  const [name, setName] = React.useState("");
  const [loading, setLoading] = useState(true);
  const [selectedRaceDetailsId, setSelectedRaceDetailsId] = React.useState("");
  const [creating, setCreating] = React.useState(false);
  const [error, setError] = useState("");

  async function handleCreateCharacter() {
    if (!name.trim() || !selectedRaceDetailsId) {
      alert("Please enter a name and select a race");
      return;
    }

    try {
      setCreating(true);
      setError("");
      await createCharacter(name.trim(), Number(selectedRaceDetailsId));

      setName("");
      setSelectedRaceDetailsId("");
      onCharacterCreated();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create character.");
    } finally {
      setCreating(false);
    }
  }

  useEffect(() => {
    const controller = new AbortController();
    async function fetchData() {
      try {
        setLoading(true);

        const raceDetailsData = await loadRaces(controller.signal);
        setraceDetails(raceDetailsData);

      } catch (err) {
        if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "Failed to load races.");
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    if (character?.id) {
      fetchData();
    }
    return () => controller.abort();
  }, [character.id]);

  if (loading) {
    return <div>Loading character details...</div>;
  }

  return (
    <div
      id="vw-character-details"
      className="cw-container auto-width auto-height margin-top-bot-10 margin-left-5"
    >
        <div id="character-detail-grid" className="new-character-detail-grid-container-row">
            {error && <p role="alert">{error}</p>}
            
            <input
                name="name"
                type="text"
                placeholder="name"
                value={name}
                onChange={(e) => setName(e.target.value)}
                className="max-height-40"
                autoFocus
            />

            <select
              id="RaceDetailsSelector"
              name="raceDetailsId"
              value={selectedRaceDetailsId}
              onChange={(e) => setSelectedRaceDetailsId(e.target.value)}
              className="max-height-40"
            >
              <option value="" disabled>
                Select race
              </option>

              {raceDetails.map((race) => (
                <option key={race.id} value={race.id}>
                  {race.name}
                </option>
              ))}
            </select>

            <button
              type="button"
              onClick={handleCreateCharacter}
              disabled={creating || !name.trim() || !selectedRaceDetailsId}
              className="max-height-40"
            >
              {creating ? "Creating..." : "Create character"}
            </button>
        </div>
    </div>
  );
}
