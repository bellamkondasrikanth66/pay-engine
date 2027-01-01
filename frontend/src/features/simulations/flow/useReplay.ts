import { useEffect, useState } from 'react';

/** How long a moment stays on the screen at normal speed. It says nothing about the real duration. */
export const MOMENT_MS = 1_500;

export const SPEEDS = [0.5, 1, 2] as const;

export type Speed = (typeof SPEEDS)[number];

/** The position is null as long as nobody has asked for a replay. Then the result is shown. */
type Playback = { position: number | null; playing: boolean };

/**
 * Goes through the moments of a run that is over. It only counts: it has no access to the run, and
 * nothing is requested or sent.
 */
export function useReplay(length: number) {
  const [{ position, playing }, setPlayback] = useState<Playback>({ position: null, playing: false });
  const [speed, setSpeed] = useState<Speed>(1);
  const last = length - 1;

  useEffect(() => {
    if (playing && position !== null) {
      const next = position + 1;
      const timer = window.setTimeout(
        () => setPlayback({ position: next, playing: next < last }),
        MOMENT_MS / speed,
      );
      return () => window.clearTimeout(timer);
    }
  }, [playing, position, speed, last]);

  return {
    position,
    playing,
    speed,
    setSpeed,
    atEnd: position === last,
    /** Continues where the replay was paused, or begins again after the end. */
    play: () =>
      setPlayback({ position: position === null || position >= last ? 0 : position, playing: last > 0 }),
    pause: () => setPlayback({ position, playing: false }),
    restart: () => setPlayback({ position: 0, playing: last > 0 }),
    next: () =>
      setPlayback({ position: position === null ? 0 : Math.min(position + 1, last), playing: false }),
    previous: () => setPlayback({ position: Math.max((position ?? last) - 1, 0), playing: false }),
  };
}

export type Replay = ReturnType<typeof useReplay>;
