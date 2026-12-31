import { FinancialChart } from '@/components/charts/FinancialChart';
import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import type { TimelineEntry } from '@/features/payments/api';
import { type DateRange, formatRange } from '@/lib/dateRange';
import { formatAxisMoney } from '@/lib/money';
import { cn } from '@/lib/utils';

import {
  type ActiveDays,
  type Interval,
  type Metric,
  type Periods,
  toChartPoints,
  toHourlyPoints,
} from './metrics';

type TrendCardProps = {
  metric: Metric;
  range: DateRange;
  periods: Periods | null;
  /** Shows only these days, by the hour. The entries are null until they have arrived. */
  byHour: (ActiveDays & { entries: TimelineEntry[] | null }) | null;
  /** Offers the choice between hours and days */
  onIntervalChange?: (interval: Interval) => void;
  stale: boolean;
  error: unknown;
  onRetry: () => void;
  className?: string;
};

export function TrendCard(props: TrendCardProps) {
  const { metric, range, periods, byHour, onIntervalChange, stale, error, onRetry, className } = props;
  const title = `${metric.label} over time`;
  const empty =
    periods && ![...periods.current, ...periods.previous].some((entry) => entry.totalPayments > 0);
  const points = byHour
    ? byHour.entries && toHourlyPoints(metric, byHour.entries)
    : periods && toChartPoints(metric, periods, range.days === 1 ? 'hour' : 'day');
  const compared = points?.some((point) => point.previous !== null);
  const shown = byHour ?? range;

  return (
    <Card aria-labelledby="trend-title" className={cn('flex flex-col p-4 sm:p-6', className)}>
      <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-3">
        <div>
          <h2 id="trend-title" className="text-lg leading-6 font-semibold tracking-[-0.02em]">
            {title}
          </h2>
          <ul className="mt-2 flex flex-wrap items-center gap-x-7 gap-y-1 text-sm text-muted-foreground">
            <li className="flex items-center gap-2">
              <span className="size-2.5 rounded-full bg-primary" aria-hidden="true" />
              {formatRange(shown.from, shown.to)}
              {byHour && ', by hour'}
            </li>
            {compared && (
              <li className="flex items-center gap-2">
                <span className="w-5 border-t-2 border-dashed border-(--chart-previous)" aria-hidden="true" />
                Previous period
              </li>
            )}
          </ul>
        </div>
        {onIntervalChange && <IntervalSwitch value={byHour ? 'hour' : 'day'} onChange={onIntervalChange} />}
      </div>
      <div className={cn('mt-3 flex-1 transition-opacity', stale && 'opacity-60')} aria-busy={stale}>
        {empty ? (
          <EmptyState title="No payments in this period" className="h-62 py-0">
            There were also none in the period before, so there is nothing to compare.
          </EmptyState>
        ) : points ? (
          <FinancialChart
            title={title}
            points={points}
            formatAxis={metric.isMoney ? formatAxisMoney : (value) => value.toLocaleString('en-US')}
            wholeNumbers={!metric.isMoney}
          />
        ) : error ? (
          <ErrorState
            title="The chart could not be loaded"
            error={error}
            onRetry={onRetry}
            className="h-62 py-0"
          />
        ) : (
          <div role="status" aria-label="Loading">
            <Skeleton className="h-62 w-full" />
          </div>
        )}
      </div>
      {(byHour ?? metric.note) && (
        <p className="mt-2 text-sm text-muted-foreground">
          {byHour && `All payments of ${formatRange(range.from, range.to)} were created on these days. `}
          {metric.note}
        </p>
      )}
    </Card>
  );
}

const INTERVALS = [
  { key: 'hour', label: 'Hourly' },
  { key: 'day', label: 'Daily' },
] as const;

function IntervalSwitch({ value, onChange }: { value: Interval; onChange: (interval: Interval) => void }) {
  return (
    <div
      role="group"
      aria-label="Interval of the chart"
      className="flex rounded-lg border bg-toggle-track p-0.5"
    >
      {INTERVALS.map(({ key, label }) => (
        <button
          key={key}
          type="button"
          aria-pressed={value === key}
          onClick={() => onChange(key)}
          className={cn(
            'focus-ring h-7 rounded-md px-2.5 text-sm font-medium',
            value === key
              ? 'bg-toggle-thumb text-foreground shadow-card'
              : 'text-subtle-foreground hover:text-foreground',
          )}
        >
          {label}
        </button>
      ))}
    </div>
  );
}
