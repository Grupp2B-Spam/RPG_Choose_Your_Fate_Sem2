import { useNavigate } from "react-router-dom";
import type { CharacterPathStoryProps } from "../../../types/general";
import "./CharacterPathStory.css";
import { apiPost } from "../../../api/authApi";
import { useEffect, useRef, useState } from "react";

type RecapResponse = {
  response: string;
  audioStatus: "NOT_REQUESTED" | "NO_TEXT" | "READY" | "PENDING" | "FAILED" | "UNAVAILABLE";
  audioUrl: string | null;
};

async function requestRecap(characterId: number, audio: boolean): Promise<RecapResponse> {
  return apiPost("ai/ask", { requestType: "PATH_SUMMARY", characterId, audio }, { version: "2" });
}

export default function CharacterPathStory({ character }: CharacterPathStoryProps) {
  const navigate = useNavigate();
  const [audioUrl, setAudioUrl] = useState<string | null>(null);
  const [summary, setSummary] = useState("");
  const [loadingSummary, setLoadingSummary] = useState(true);
  const audioRef = useRef<HTMLAudioElement | null>(null);

  useEffect(() => {
    let active = true;
    setLoadingSummary(true);
    setSummary("");
    setAudioUrl(null);
    void requestRecap(character.characterId, false).then(
      (result) => { if (active) setSummary(result.response); },
      (err: unknown) => { if (active) { console.error(err); setSummary("Failed to load character path."); } },
    ).finally(() => { if (active) setLoadingSummary(false); });
    return () => { active = false; };
  }, [character.characterId]);

  const fetchAudio = async () => {
    try {
      const result = await requestRecap(character.characterId, true);
      setSummary(result.response);
      if (result.audioStatus === "READY" && result.audioUrl) {
        setAudioUrl(result.audioUrl);
        setTimeout(() => { void audioRef.current?.play().catch(console.error); }, 100);
      } else {
        alert(result.audioStatus === "PENDING" ? "Audio is being generated. Please try again shortly." : "Audio is not available yet.");
      }
    } catch (err) {
      console.error(err);
      alert("Failed to load audio.");
    }
  };

  const handleStartGame = () => {
    localStorage.setItem("characterId", character.characterId.toString());
    navigate("/game");
  };

  return (
    <div id="character-path-story" className="cw-container-row auto-width auto-height">
      <p>Story so far for {character.characterName}</p>
      <button onClick={fetchAudio} className="max-height-40">Generate Audio</button>
      {audioUrl && <audio ref={audioRef} src={audioUrl} />}
      <div id="paragraph">{loadingSummary ? "Loading story..." : summary}</div>
      <button onClick={handleStartGame}>Play</button>
    </div>
  );
}
