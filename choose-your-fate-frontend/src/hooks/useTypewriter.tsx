import { useEffect, useState } from "react";

export function useTypewriter(text: string, speed = 30) {
  const [progress, setProgress] = useState({ text, speed, length: 0 });

  useEffect(() => {
    let i = 0;

    const interval = setInterval(() => {
      i++;
      setProgress({ text, speed, length: i });

      if (i > text.length) {
        clearInterval(interval);
      }
    }, speed);

    return () => clearInterval(interval);
  }, [text, speed]);

  return progress.text === text && progress.speed === speed ? text.slice(0, progress.length) : "";
}
