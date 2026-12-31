import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useSearchParams } from 'react-router';

import { DateRangeSelector } from '@/components/shared/DateRangeSelector';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import { PageHeader } from '@/components/shared/PageHeader';
import { NewPaymentButton } from '@/features/payments/create/NewPaymentButton';
import { useToday } from '@/hooks/useToday';
import { rangeFromParams, rangeToParams } from '@/lib/dateRange';

import { MetricCard } from './MetricCard';
import { compare, formatMetric, type Metric, METRICS, splitTimeline, toSparkline } from './metrics';
import { previousSummaryQuery, summaryQuery, timelineQuery } from './queries';
import { RecentPayments } from './RecentPayments';
import { StatusCard } from './StatusCard';
import { TrendCard } from './TrendCard';

export function OverviewPage() {
  const [params, setParams] = useSearchParams();
  const today = useToday();
  // eslint-disable-next-line react-hooks/exhaustive-deps -- a new day moves the range
  const range = useMemo(() => rangeFromParams(params), [params, today]);
  const [metric, setMetric] = useState<Metric>(METRICS[0]);

  const summary = useQuery(summaryQuery(range));
  const previous = useQuery(previousSummaryQuery(range));
  const timeline = useQuery(timelineQuery(range));
  // The answer for another range must not be divided at the boundary of this one.
  const [shown, setShown] = useState(range);
  if (shown !== range && !timeline.isPlaceholderData && timeline.data) {
    setShown(range);
  }
  const chartRange = timeline.isPlaceholderData ? shown : range;
  const periods = useMemo(
    () => (timeline.data ? splitTimeline(timeline.data, chartRange) : null),
    [timeline.data, chartRange],
  );

  return (
    <>
      <PageHeader title="Overview">
        <DateRangeSelector value={range} onChange={(next) => setParams(rangeToParams(next))} />
        <NewPaymentButton className="max-sm:flex-1" />
      </PageHeader>

      <section aria-label="Key figures" className="mb-5">
        {!summary.data && summary.isError ? (
          <ErrorState
            title="The key figures could not be loaded"
            error={summary.error}
            onRetry={() => void summary.refetch()}
            retrying={summary.isFetching}
            className="rounded-xl border bg-card"
          />
        ) : (
          <div className="grid grid-cols-2 gap-3 sm:gap-4.5 lg:grid-cols-4">
            {METRICS.map((item) =>
              summary.data ? (
                <MetricCard
                  key={item.key}
                  label={item.label}
                  value={formatMetric(item, item.total(summary.data))}
                  comparison={
                    previous.data && !previous.isPlaceholderData && !summary.isPlaceholderData
                      ? compare(item, summary.data, previous.data)
                      : null
                  }
                  detail={item.detail(summary.data)}
                  sparkline={periods && toSparkline(item, periods.current)}
                  selected={item.key === metric.key}
                  onSelect={() => setMetric(item)}
                />
              ) : (
                <Skeleton key={item.key} className="h-34 rounded-xl" />
              ),
            )}
          </div>
        )}
      </section>

      <div className="mb-5 grid gap-4.5 lg:grid-cols-[minmax(0,2.25fr)_minmax(0,1fr)]">
        <TrendCard
          metric={metric}
          range={chartRange}
          periods={periods}
          stale={timeline.isPlaceholderData}
          error={timeline.error}
          onRetry={() => void timeline.refetch()}
        />
        <StatusCard
          summary={summary.data}
          range={range}
          stale={summary.isPlaceholderData}
          error={summary.error}
          onRetry={() => void summary.refetch()}
        />
      </div>

      <RecentPayments range={range} />
    </>
  );
}
