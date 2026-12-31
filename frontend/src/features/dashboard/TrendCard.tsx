import { FinancialChart } from '@/components/charts/FinancialChart';
import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import { type DateRange, formatRange } from '@/lib/dateRange';
import { formatAxisMoney } from '@/lib/money';
import { cn } from '@/lib/utils';

import { type Metric, type Periods, toChartPoints } from './metrics';

type TrendCardProps = {
  metric: Metric;
  range: DateRange;
  periods: Periods | null;
  stale: boolean;
  error: unknown;
  onRetry: () => void;
  className?: string;
};

export function TrendCard({ metric, range, periods, stale, error, onRetry, className }: TrendCardProps) {
  const title = `${metric.label} over time`;
  const empty =
    periods && ![...periods.current, ...periods.previous].some((entry) => entry.totalPayments > 0);

  return (
    <Card aria-labelledby="trend-title" className={cn('flex flex-col p-4 sm:p-6', className)}>
      <h2 id="trend-title" className="text-lg leading-6 font-semibold tracking-[-0.02em]">
        {title}
      </h2>
      <ul className="mt-2 mb-3 flex flex-wrap items-center gap-x-7 gap-y-1 text-sm text-muted-foreground">
        <li className="flex items-center gap-2">
          <span className="size-2.5 rounded-full bg-primary" aria-hidden="true" />
          {formatRange(range.from, range.to)}
        </li>
        <li className="flex items-center gap-2">
          <span className="w-5 border-t-2 border-dashed border-(--chart-previous)" aria-hidden="true" />
          Previous period
        </li>
      </ul>
      <div className={cn('flex-1 transition-opacity', stale && 'opacity-60')} aria-busy={stale}>
        {empty ? (
          <EmptyState title="No payments in this period" className="h-62 py-0">
            There were also none in the period before, so there is nothing to compare.
          </EmptyState>
        ) : periods ? (
          <FinancialChart
            title={title}
            points={toChartPoints(metric, periods, range.days === 1)}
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
      {metric.note && <p className="mt-2 text-sm text-muted-foreground">{metric.note}</p>}
    </Card>
  );
}
