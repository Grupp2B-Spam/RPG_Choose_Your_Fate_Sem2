import { useNavigate } from "react-router-dom";
import type { CharacterPathStoryProps } from "../../../types/general";
import "./CharacterPathStory.css";
import { requestRecap } from "../../../api/gameApi";
import { useEffect, useRef, useState } from "react";

export default function CharacterPathStory({ character }: CharacterPathStoryProps) {
  const navigate = useNavigate();
  const [audioUrl, setAudioUrl] = useState<string | null>(null);
  const [summary, setSummary] = useState("");
  const [loadingSummary, setLoadingSummary] = useState(true);
  const [loadingAudio, setLoadingAudio] = useState(false);
  const [error, setError] = useState("");
  const [audioMessage, setAudioMessage] = useState("");
  const requests = useRef<AbortController | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    requests.current = controller;
    void requestRecap(character.characterId, false, controller.signal).then(
      (result) => { if (!controller.signal.aborted) setSummary(result.response); },
      (err: unknown) => { if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "Failed to load character path."); },
    ).finally(() => { if (!controller.signal.aborted) setLoadingSummary(false); });
    return () => controller.abort();
  }, [character.characterId]);

  const fetchAudio = async () => {
    const signal = requests.current?.signal;
    if (!signal || loadingAudio) return;
    setLoadingAudio(true);
    setAudioMessage("");
    setAudioUrl(null);
    try {
      const result = await requestRecap(character.characterId, true, signal);
      setSummary(result.response);
      if (result.audioStatus === "READY" && result.audioUrl) {
        setAudioUrl(result.audioUrl);
      } else {
        setAudioMessage(result.audioStatus === "PENDING" ? "Audio is being generated. Request audio again shortly."
          : result.audioStatus === "NO_TEXT" ? "There is no story text to narrate yet."
          : result.audioStatus === "FAILED" ? "Audio generation failed."
          : "Audio is not available yet.");
      }
    } catch (err) {
      if (!signal.aborted) setAudioMessage(err instanceof Error ? err.message : "Failed to load audio.");
    } finally {
      if (!signal.aborted) setLoadingAudio(false);
    }
  };

  const handleStartGame = () => {
    sessionStorage.setItem("characterId", character.characterId.toString());
    navigate("/game");
  };

  return (
    <div id="character-path-story" className="cw-container-row auto-width auto-height">
      <p>Story so far for {character.characterName}</p>
      <button onClick={fetchAudio} disabled={loadingSummary || loadingAudio || !summary || Boolean(error)} className="max-height-40">
        {loadingAudio ? "Requesting audio..." : "Request audio"}
      </button>
      {audioUrl && <audio controls autoPlay src={audioUrl} />}
      {audioMessage && <p role="status">{audioMessage}</p>}
      {error && <p role="alert">{error}</p>}
      <div id="paragraph">{loadingSummary ? "Loading story..." : summary || (!error && "No story recorded yet.")}</div>
      <button onClick={handleStartGame}>Play</button>
    </div>
  );
}
