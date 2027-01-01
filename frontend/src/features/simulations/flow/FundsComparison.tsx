import { formatMoney, fromCents, toCents } from '@/lib/money';

import type { Run } from '../api';

/** What the account had, next to what the payment needed. Both amounts come from the services. */
export function FundsComparison({ run }: { run: Run }) {
  const [available, requested] = [run.evidence.balances[0]?.source, run.evidence.payments[0]?.amount];
  if (!available || !requested || toCents(requested) <= toCents(available)) {
    return null;
  }
  const shortfall = fromCents(toCents(requested) - toCents(available));
  // Only for the length of a bar. A hundredth of a percent is more than exact enough for that.
  const share = Number((toCents(available) * 10_000n) / toCents(requested)) / 100;
  return (
    <dl aria-label="Available and requested funds" className="grid gap-3 border-t px-4 py-4 text-sm sm:px-6">
      <div className="grid items-center gap-x-4 gap-y-1 sm:grid-cols-[9rem_1fr_6rem]">
        <dt className="text-muted-foreground">Available balance</dt>
        <dd className="font-semibold tabular-nums sm:order-last sm:text-right">{formatMoney(available)}</dd>
        <div className="flex h-3 gap-0.5" aria-hidden="true">
          <span className="rounded-sm bg-(--status-completed)" style={{ width: `${share}%` }} />
          <span className="flex-1 rounded-sm border border-dashed border-destructive bg-destructive-tint" />
        </div>
      </div>
      <div className="grid items-center gap-x-4 gap-y-1 sm:grid-cols-[9rem_1fr_6rem]">
        <dt className="text-muted-foreground">Requested amount</dt>
        <dd className="font-semibold tabular-nums sm:order-last sm:text-right">{formatMoney(requested)}</dd>
        <div className="h-3 rounded-sm bg-(--status-other)" aria-hidden="true" />
      </div>
      <div className="grid items-center gap-x-4 sm:grid-cols-[9rem_1fr_6rem]">
        <dt className="font-medium text-destructive-text">Shortfall</dt>
        <dd className="font-semibold text-destructive-text tabular-nums sm:col-start-3 sm:text-right">
          {formatMoney(shortfall)}
        </dd>
      </div>
    </dl>
  );
}
