import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { chooseOption, loadCharacter, loadNextScenes, loadScene } from "../api/gameApi";
import { ShowDialog } from "../components/ShowDialog/ShowDialog";
import { useAuth } from "../context/AuthContext";
import type { Scene, SceneResponse } from "../types/general";

function toDialogScene(scene: SceneResponse): Scene {
    return {
        id: scene.id,
        dialog: scene.title ? [scene.title, scene.text] : [scene.text],
        img: "/images/Welcome.png",
        choices: scene.choices.map((choice) => ({
            id: choice.id,
            name: choice.text,
            destination_id: choice.nextSceneId ?? scene.id,
        })),
    };
}

export default function Game() {
    const { loading: authLoading } = useAuth();
    const [scene, setScene] = useState<Scene | null>(null);
    const [loading, setLoading] = useState(true);
    const [transitioning, setTransitioning] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [retryScene, setRetryScene] = useState<string | null>(null);
    const [finished, setFinished] = useState(false);
    const [visit, setVisit] = useState(0);
    const choosing = useRef(false);
    const cache = useRef(new Map<string, SceneResponse>());
    const lifetime = useRef<AbortController | null>(null);

    const prefetchDestinations = useCallback(async (sceneId: string, characterId: number, signal: AbortSignal) => {
        try {
            const destinations = await loadNextScenes(sceneId, signal);
            await Promise.allSettled(destinations.map(async ({ id }) => {
                const next = await loadScene(id, characterId, signal);
                if (!signal.aborted) cache.current.set(`${characterId}:${id}`, next);
            }));
        } catch {
            // Prefetch is optional. A selected destination is loaded normally if absent.
        }
    }, []);

    const showScene = useCallback(async (id: string | number, characterId: number, signal: AbortSignal) => {
        const next = cache.current.get(`${characterId}:${id}`) ?? await loadScene(id, characterId, signal);
        if (signal.aborted) return;
        setScene(toDialogScene(next));
        setVisit((current) => current + 1);
        void prefetchDestinations(String(id), characterId, signal);
    }, [prefetchDestinations]);

    useEffect(() => {
        if (authLoading) return;
        const controller = new AbortController();
        lifetime.current = controller;
        void (async () => {
            try {
                const characterId = Number(sessionStorage.getItem("characterId"));
                if (!Number.isSafeInteger(characterId) || characterId <= 0) throw new Error("No character selected.");
                const character = await loadCharacter(characterId, controller.signal);
                if (character.sceneId === "") throw new Error("The character has no current scene.");
                await showScene(character.sceneId, characterId, controller.signal);
            } catch (reason) {
                if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "Failed to load game.");
            } finally {
                if (!controller.signal.aborted) setLoading(false);
            }
        })();
        return () => controller.abort();
    }, [authLoading, showScene]);

    async function goTo(_destinationSceneId: string | number, choiceId: string | number) {
        const signal = lifetime.current?.signal;
        if (!scene || !signal || choosing.current || retryScene || finished) return;
        choosing.current = true;
        setTransitioning(true);
        setError(null);
        try {
            const characterId = Number(sessionStorage.getItem("characterId"));
            if (!Number.isSafeInteger(characterId) || characterId <= 0) throw new Error("No character selected.");
            // Publish the choice first. Only the server's receipt decides the destination.
            const receipt = await chooseOption(scene.id, choiceId, characterId);
            if (signal.aborted) return;
            if (!receipt.nextSceneId) {
                setFinished(true);
                return;
            }
            setRetryScene(receipt.nextSceneId);
            await showScene(receipt.nextSceneId, characterId, signal);
            setRetryScene(null);
        } catch (reason) {
            if (!signal.aborted) setError(reason instanceof Error ? reason.message : "The choice could not be completed.");
        } finally {
            choosing.current = false;
            if (!signal.aborted) setTransitioning(false);
        }
    }

    async function retryDestination() {
        const signal = lifetime.current?.signal;
        if (!retryScene || !signal || choosing.current) return;
        choosing.current = true;
        setTransitioning(true);
        try {
            // The choice was already accepted: retry the read, never republish the action.
            const characterId = Number(sessionStorage.getItem("characterId"));
            if (!Number.isSafeInteger(characterId) || characterId <= 0) throw new Error("No character selected.");
            await showScene(retryScene, characterId, signal);
            setRetryScene(null);
            setError(null);
        } catch (reason) {
            if (!signal.aborted) setError(reason instanceof Error ? reason.message : "The next scene could not be loaded.");
        } finally {
            choosing.current = false;
            if (!signal.aborted) setTransitioning(false);
        }
    }

    if (loading) return <p role="status">Loading game...</p>;
    if (!scene) return <div><p role="alert">{error ?? "No scene loaded."}</p><Link to="/account">Back to characters</Link></div>;

    return <>
        {error && <p role="alert">{error}</p>}
        {retryScene && <button disabled={transitioning} onClick={() => { void retryDestination(); }}>Load next scene</button>}
        {finished && <p>Your journey has reached its end. <Link to="/account">Back to characters</Link></p>}
        <ShowDialog key={visit} nextscene={scene} changeScene={goTo} disabled={transitioning || Boolean(retryScene) || finished} />
    </>;
}
