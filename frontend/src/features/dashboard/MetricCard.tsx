import { ArrowDownRightIcon, ArrowRightIcon, ArrowUpRightIcon } from 'lucide-react';

import { Sparkline } from '@/components/charts/Sparkline';
import { cn } from '@/lib/utils';

import type { Comparison } from './metrics';

type MetricCardProps = {
  label: string;
  value: string;
  comparison: Comparison | null;
  /** Takes the place of the comparison if there is nothing to compare with. */
  detail: string;
  sparkline: number[] | null;
  selected: boolean;
  onSelect: () => void;
};

/** A number for the whole period. Choosing it shows its development in the large chart. */
export function MetricCard({
  label,
  value,
  comparison,
  detail,
  sparkline,
  selected,
  onSelect,
}: MetricCardProps) {
  return (
    <button
      type="button"
      aria-pressed={selected}
      onClick={onSelect}
      className={cn(
        'focus-ring flex min-h-34 min-w-0 flex-col rounded-xl border bg-card p-4 text-left shadow-card transition-colors sm:px-5.75 sm:py-4.75',
        selected ? 'border-primary ring-[0.5px] ring-primary' : 'hover:border-muted-foreground/50',
      )}
    >
      <span className="flex h-5.5 w-full items-center justify-between gap-2">
        <span className={cn('font-medium', selected ? 'text-brand-text' : 'text-muted-foreground')}>
          {label}
        </span>
        <span className="-mr-1 hidden sm:block">{sparkline && <Sparkline values={sparkline} />}</span>
      </span>
      <span className="@container mt-1.5 block w-full">
        <span
          className="block leading-10 font-bold tracking-[-0.03em] whitespace-nowrap"
          // Long amounts become smaller and are never cut off.
          style={{ fontSize: `min(2rem, ${(100 / (value.length * 0.6)).toFixed(2)}cqi)` }}
        >
          {value}
        </span>
      </span>
      <span className="mt-auto pt-1.5 text-sm">
        {comparison && <ComparisonText comparison={comparison} detail={detail} />}
      </span>
    </button>
  );
}

const DIRECTIONS = {
  up: { icon: ArrowUpRightIcon, colour: 'text-success-text' },
  down: { icon: ArrowDownRightIcon, colour: 'text-destructive-text' },
  none: { icon: ArrowRightIcon, colour: 'text-muted-foreground' },
};

function ComparisonText({ comparison, detail }: { comparison: Comparison; detail: string }) {
  if (comparison.kind !== 'change') {
    return (
      <span className="text-muted-foreground tabular-nums">
        {comparison.kind === 'no-data' ? detail : 'None in prior period'}
      </span>
    );
  }
  const { icon: Icon, colour } = DIRECTIONS[comparison.direction];
  return (
    <span className="text-muted-foreground">
      <span className={cn('font-medium whitespace-nowrap tabular-nums', colour)}>
        <Icon className="mr-0.5 -ml-0.5 inline size-4" aria-hidden="true" />
        {comparison.percent}
      </span>{' '}
      vs prior period
    </span>
  );
}
