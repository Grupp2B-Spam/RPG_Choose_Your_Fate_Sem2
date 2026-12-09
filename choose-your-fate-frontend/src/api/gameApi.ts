import { apiGet, apiPost } from "./authApi.ts";
import type { Character, CharacterViewResponse, ChoiceReceipt, Loadout, Racedetails, RecapResponse, SceneResponse, NextScene } from "../types/general.ts";

export const loadCharacters = (signal?: AbortSignal) =>
  apiGet<CharacterViewResponse>("characters/all/view", { signal });

export const loadCharacter = (id: number, signal?: AbortSignal) =>
  apiGet<Character>(`characters/${id}`, { signal });

export const loadRaces = (signal?: AbortSignal) =>
  apiGet<Racedetails[]>("race-details", { signal });

export const createCharacter = (name: string, raceDetailsId: number) =>
  apiPost<Character>("characters", { name, raceDetailsId });

export const loadLoadout = (id: number, signal?: AbortSignal) =>
  apiGet<Loadout>(`loadout/${id}`, { signal });

export async function loadScene(id: string | number, characterId: number, signal?: AbortSignal) {
  const scene = await apiGet<SceneResponse>(`/scenes/${encodeURIComponent(id)}?characterId=${encodeURIComponent(characterId)}`, { signal });
  if (!Array.isArray(scene.choices) || typeof scene.text !== "string") {
    throw new Error("The scene service has not supplied playable scene text and choices.");
  }
  return scene;
}

export const loadNextScenes = (id: string | number, signal?: AbortSignal) =>
  apiGet<NextScene[]>(`/scenes/${encodeURIComponent(id)}/nextscenes`, { signal });

export const chooseOption = (sceneId: string | number, choiceId: string | number, characterId: number) =>
  apiPost<ChoiceReceipt>(`/scenes/${encodeURIComponent(sceneId)}/choices/${encodeURIComponent(choiceId)}`,
    { characterId: String(characterId) });

export const requestRecap = (characterId: number, audio: boolean, signal?: AbortSignal) =>
  apiPost<RecapResponse>("ai/ask", { requestType: "PATH_SUMMARY", characterId, audio }, { version: "2", signal });
