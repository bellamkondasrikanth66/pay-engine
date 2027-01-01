import type { Tone } from '@/components/shared/StatusBadge';
import { cn } from '@/lib/utils';

import type { Metric } from '../evidence/results';

const COLUMNS: Record<number, string> = { 3: 'sm:grid-cols-3', 4: 'sm:grid-cols-4' };

const VALUES: Record<Tone, string> = {
  success: 'text-success-text',
  warning: 'text-warning-text',
  error: 'text-destructive-text',
  info: 'text-info-text',
  neutral: '',
};

type KeyFiguresProps = {
  figures: Metric[];
  /** Stands for a value that nobody knows, which is something else than zero. */
  missing: string;
};

/** The numbers that matter most, next to each other. */
export function KeyFigures({ figures, missing }: KeyFiguresProps) {
  return (
    <dl
      aria-label="Key figures"
      className={cn(
        // The gaps show the colour behind them, which makes the lines between the cells.
        'grid grid-cols-2 gap-px border-t bg-border',
        COLUMNS[figures.length] ?? 'sm:grid-cols-5',
      )}
    >
      {figures.map(({ label, value, tone = 'neutral', note }) => (
        <div
          key={label}
          className="flex flex-col justify-between bg-card px-4 py-3 last:odd:col-span-2 sm:px-3.5 sm:last:odd:col-span-1 lg:px-6"
        >
          <dt className="text-sm text-muted-foreground">
            {label}
            {note && <span className="block text-xs">{note}</span>}
          </dt>
          {value === null ? (
            <dd className="mt-0.5 leading-7 text-muted-foreground">{missing}</dd>
          ) : (
            <dd
              className={cn(
                'mt-0.5 text-lg leading-7 font-semibold tracking-[-0.02em] whitespace-nowrap tabular-nums lg:text-xl',
                VALUES[tone],
              )}
            >
              {value}
            </dd>
          )}
        </div>
      ))}
    </dl>
  );
}
