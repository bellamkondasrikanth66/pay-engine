import { Link, useNavigate } from 'react-router';

import { DonutChart } from '@/components/charts/DonutChart';
import { Card } from '@/components/shared/Card';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import type { PaymentSummary } from '@/features/payments/api';
import { paymentsPath } from '@/features/payments/filters';
import type { DateRange } from '@/lib/dateRange';
import { cn } from '@/lib/utils';

import { distribute } from './metrics';

type StatusCardProps = {
  summary: PaymentSummary | undefined;
  range: DateRange;
  stale: boolean;
  error: unknown;
  onRetry: () => void;
};

export function StatusCard({ summary, range, stale, error, onRetry }: StatusCardProps) {
  const navigate = useNavigate();
  const shares = summary && distribute(summary);
  const pathTo = (statuses: readonly string[]) => paymentsPath({ statuses, from: range.from, to: range.to });

  return (
    <Card aria-labelledby="status-title" className="p-4 sm:p-6">
      <h2 id="status-title" className="text-lg leading-6 font-semibold tracking-[-0.02em]">
        Payment status
      </h2>
      {shares ? (
        <div className={cn('transition-opacity', stale && 'opacity-60')} aria-busy={stale}>
          <div className="pt-4">
            <DonutChart
              total={summary.totalPayments}
              unit={summary.totalPayments === 1 ? 'Payment' : 'Payments'}
              segments={shares.map(({ group, count }) => ({ ...group, count }))}
              onSelect={(key) => {
                const share = shares.find(({ group }) => group.key === key);
                if (share) {
                  void navigate(pathTo(share.group.statuses));
                }
              }}
            />
          </div>
          <ul className="mt-4">
            {shares.map(({ group, count, percent }) => (
              <li key={group.key}>
                <Link
                  to={pathTo(group.statuses)}
                  className="focus-ring -mx-2 flex h-7.5 items-center rounded-md px-2 hover:bg-muted"
                >
                  <span
                    className="mr-2 size-2.5 rounded-full"
                    style={{ background: group.colour }}
                    aria-hidden="true"
                  />
                  {group.label}
                  <span className="ml-auto font-semibold tabular-nums">{count.toLocaleString('en-US')}</span>
                  <span className="w-15 text-right text-sm text-muted-foreground tabular-nums">
                    {percent}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </div>
      ) : error ? (
        <ErrorState title="The distribution could not be loaded" error={error} onRetry={onRetry} />
      ) : (
        <div role="status" aria-label="Loading" className="pt-4">
          <Skeleton className="mx-auto size-40 rounded-full" />
          <Skeleton className="mt-6 h-24 w-full" />
        </div>
      )}
    </Card>
  );
}
