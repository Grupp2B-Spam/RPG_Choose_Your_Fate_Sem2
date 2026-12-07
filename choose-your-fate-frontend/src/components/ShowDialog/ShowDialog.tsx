import { useState } from "react";
import { useTypewriter } from "../../hooks/useTypewriter";
import type { Choice, Scene } from "../../types/general";
import "./ShowDialog.css";

type Props = {
  nextscene: Scene;
  changeScene: (destinationSceneId: string | number, choiceId: string | number) => void;
  disabled?: boolean;
};

export function ShowDialog({ nextscene, changeScene, disabled = false }: Props) {
  const [index, setIndex] = useState(0);
  const text = nextscene.dialog[index];
  const typed = useTypewriter(text);

  function nextLine() {
    if (index < nextscene.dialog.length - 1) {
      setIndex(index + 1);
    }
  }

  return (
    <div className="App" onClick={nextLine}>
      <img
        src={nextscene.img}
        alt="sceneId"
        style={{ width: "100vw", height: "99vh", objectFit: "contain" }}
      />

      <div className="dialogContainer">
        <div className="dialogTextContainer">
          {typed}
        </div>
      </div>
      {index >= nextscene.dialog.length - 1 && (
      <div className="dialogChoiceContainer">
        {nextscene.choices.map((choice: Choice) => (
          <button
            type="button"
            key={choice.id}
            className="choice"
            disabled={disabled}
            onClick={(event) => {
              event.stopPropagation();
              changeScene(choice.destination_id, choice.id);
            }}
          >
            {choice.name}
          </button>
        ))}
      </div>
      )}
    </div>
  );
}
