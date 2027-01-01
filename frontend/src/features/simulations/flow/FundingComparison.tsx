import { EqualIcon, EqualNotIcon } from 'lucide-react';

import { cn } from '@/lib/utils';

import type { Run } from '../api';

const SUFFIX = ': money owed to customers equals the funding';

/**
 * Everything that customers have must have come from the funding account. Both sides of this equation
 * are calculated by the ledger, separately for each area that was examined.
 */
export function FundingComparison({ run }: { run: Run }) {
  const checks = run.evidence.expectations.filter(({ title }) => title.endsWith(SUFFIX));
  if (checks.length === 0) {
    return null;
  }
  return (
    <ul
      aria-label="Customer balances and funding"
      className="grid border-t max-lg:divide-y lg:grid-cols-2 lg:divide-x"
    >
      {checks.map(({ title, expected, actual, outcome }) => {
        const Sign = outcome === 'CONFIRMED' ? EqualIcon : EqualNotIcon;
        return (
          <li key={title} className="px-4 py-3.5 sm:px-6">
            <p className="mb-1.5 font-medium">{title.slice(0, -SUFFIX.length)}</p>
            <div className="flex items-center gap-4">
              <Side label="Customer balances" value={actual} />
              <Sign
                aria-hidden="true"
                className={cn(
                  'size-5 shrink-0',
                  outcome === 'CONFIRMED' ? 'text-success' : 'text-destructive',
                )}
              />
              <Side label="Funding account" value={expected} />
            </div>
            <p
              className={cn(
                'mt-1.5 text-sm',
                outcome === 'CONFIRMED' ? 'text-success-text' : 'text-destructive-text',
              )}
            >
              {outcome === 'CONFIRMED'
                ? 'Both sides agree'
                : outcome === 'CONTRADICTED'
                  ? 'The two sides differ'
                  : 'Could not be verified'}
            </p>
          </li>
        );
      })}
    </ul>
  );
}

const Side = ({ label, value }: { label: string; value: string }) => (
  <p className="min-w-0">
    <span className="block text-sm text-muted-foreground">{label}</span>
    <span className="font-semibold tabular-nums">{value}</span>
  </p>
);
