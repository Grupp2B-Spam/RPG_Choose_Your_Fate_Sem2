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
  const [error, setError] = useState("");
  const [audioMessage, setAudioMessage] = useState("");
  const audio = useRef<HTMLAudioElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    let retry: ReturnType<typeof setTimeout> | undefined;
    const loadRecap = async () => {
      try {
        const result = await requestRecap(character.characterId, true, controller.signal);
        if (controller.signal.aborted) return;
        setSummary(result.response);
        setLoadingSummary(false);
        if (result.audioStatus === "READY" && result.audioUrl) {
          setAudioUrl(result.audioUrl);
          setAudioMessage("");
        } else if (result.audioStatus === "PENDING") {
          setAudioMessage("Audio is being generated.");
          retry = setTimeout(() => { void loadRecap(); }, 5000);
        } else {
          setAudioMessage(result.audioStatus === "NO_TEXT" ? "There is no story text to narrate yet."
            : result.audioStatus === "FAILED" ? "Audio generation failed."
            : "Audio is not available yet.");
        }
      } catch (err) {
        if (controller.signal.aborted) return;
        if (retry) setAudioMessage(err instanceof Error ? err.message : "Failed to load audio.");
        else setError(err instanceof Error ? err.message : "Failed to load character path.");
        setLoadingSummary(false);
      }
    };
    void loadRecap();
    return () => { controller.abort(); clearTimeout(retry); };
  }, [character.characterId]);

  const playAudio = async () => {
    try {
      await audio.current?.play();
      setAudioMessage("");
    } catch {
      setAudioMessage("Could not play audio.");
    }
  };

  const handleStartGame = () => {
    sessionStorage.setItem("characterId", character.characterId.toString());
    navigate("/game");
  };

  return (
    <div id="character-path-story" className="cw-container-row auto-width auto-height">
      <p>Story so far for {character.characterName}</p>
      <button onClick={playAudio} disabled={!audioUrl} className="max-height-40">
        Play audio
      </button>
      {audioUrl && <audio ref={audio} src={audioUrl} preload="none" />}
      {audioMessage && <p role="status">{audioMessage}</p>}
      {error && <p role="alert">{error}</p>}
      <div id="paragraph">{loadingSummary ? "Loading story..." : summary || (!error && "No story recorded yet.")}</div>
      <button onClick={handleStartGame}>Play</button>
    </div>
  );
}
