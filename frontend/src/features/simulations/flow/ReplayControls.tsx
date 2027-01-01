import {
  ChevronLeftIcon,
  ChevronRightIcon,
  type LucideIcon,
  PauseIcon,
  PlayIcon,
  RotateCcwIcon,
} from 'lucide-react';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

import type { Frame } from './model';
import { type Replay, SPEEDS } from './useReplay';

type ReplayControlsProps = { replay: Replay; frames: Frame[]; recorded: boolean };

/** Plays the recorded moments of a run once more. "Run again" is another button, which starts a new run. */
export function ReplayControls({ replay, frames, recorded }: ReplayControlsProps) {
  const { position, playing, speed, atEnd } = replay;
  const step = position === null ? null : `Step ${position + 1} of ${frames.length}`;
  return (
    <div
      role="group"
      aria-labelledby="replay-title"
      className="flex flex-wrap items-center gap-x-2.5 gap-y-2 text-sm"
    >
      <h3 id="replay-title" className="mr-1 font-medium">
        {recorded ? 'Visual replay of the recording' : 'Visual replay'}
      </h3>
      <div className="flex items-center gap-1.5">
        <Button variant="outline" size="sm" className="w-22" onClick={playing ? replay.pause : replay.play}>
          {playing ? <PauseIcon aria-hidden="true" /> : <PlayIcon aria-hidden="true" />}
          {playing ? 'Pause' : 'Play'}
        </Button>
        <IconButton icon={RotateCcwIcon} label="Restart replay" onClick={replay.restart} />
      </div>
      <div className="flex items-center">
        <IconButton
          icon={ChevronLeftIcon}
          label="Previous step"
          onClick={replay.previous}
          disabled={position === 0}
        />
        <span className="w-24 text-center text-muted-foreground tabular-nums">
          {step ?? `${frames.length} steps`}
        </span>
        <IconButton icon={ChevronRightIcon} label="Next step" onClick={replay.next} disabled={atEnd} />
      </div>
      <fieldset className="flex rounded-lg border p-0.5">
        <legend className="sr-only">Replay speed</legend>
        {SPEEDS.map((value) => (
          <label
            key={value}
            className={cn(
              'flex h-7.5 cursor-pointer items-center rounded-md px-2 tabular-nums transition-colors',
              'has-focus-visible:ring-3 has-focus-visible:ring-ring/40',
              speed === value
                ? 'bg-brand-tint font-medium text-brand-text'
                : 'text-muted-foreground hover:text-foreground',
            )}
          >
            <input
              type="radio"
              name="replay-speed"
              className="sr-only"
              checked={speed === value}
              onChange={() => replay.setSpeed(value)}
            />
            {value}x
          </label>
        ))}
      </fieldset>
      {/* Only after a step by hand. While it plays, every moment would interrupt the one before it. */}
      <p role="status" className="sr-only">
        {position !== null && !playing && `${step}. ${frames[position]?.title}`}
      </p>
    </div>
  );
}

/** How far the replay is. The text next to the buttons says the same. */
export function ReplayProgress({ position, length }: { position: number | null; length: number }) {
  return (
    <div className="flex h-1 gap-0.5 px-4 sm:px-6" aria-hidden="true">
      {Array.from({ length }, (_, index) => (
        <span
          key={index}
          className={cn(
            'flex-1 rounded-full transition-colors duration-300',
            position === null ? 'bg-transparent' : index <= position ? 'bg-primary' : 'bg-border',
          )}
        />
      ))}
    </div>
  );
}

type IconButtonProps = { icon: LucideIcon; label: string; onClick: () => void; disabled?: boolean };

/** Keeps the focus when there is nothing more to do, which a disabled button would lose. */
const IconButton = ({ icon: Icon, label, onClick, disabled = false }: IconButtonProps) => (
  <Button
    variant="ghost"
    size="icon"
    aria-label={label}
    title={label}
    aria-disabled={disabled}
    onClick={disabled ? undefined : onClick}
    className="aria-disabled:cursor-default aria-disabled:opacity-40 aria-disabled:hover:bg-transparent"
  >
    <Icon aria-hidden="true" />
  </Button>
);
