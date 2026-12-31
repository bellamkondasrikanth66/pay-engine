import type { Tone } from '@/components/shared/StatusBadge';
import { formatExactTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { HistoryEntry } from '../api';
import { describePaymentStatus } from '../status';

const DOTS: Record<Tone, string> = {
  success: 'bg-(--status-completed)',
  warning: 'bg-(--status-review)',
  error: 'bg-(--status-declined)',
  info: 'bg-(--status-refunded)',
  neutral: 'bg-(--status-other)',
};

/** Every change of the status that the payment service has recorded, oldest first. */
export function TransactionTimeline({ entries }: { entries: HistoryEntry[] }) {
  return (
    <ol>
      {entries.map((entry, index) => {
        const { label, tone } = describePaymentStatus(entry.newStatus);
        return (
          <li key={`${entry.occurredAt}-${index}`} className="relative flex gap-4 pb-6 last:pb-0">
            {index < entries.length - 1 && (
              <span
                aria-hidden="true"
                className="absolute top-3 bottom-[-0.375rem] left-1.25 w-px bg-border"
              />
            )}
            <span
              aria-hidden="true"
              className={cn('relative mt-1.5 size-2.75 shrink-0 rounded-full ring-4 ring-card', DOTS[tone])}
            />
            <div className="min-w-0">
              <p className="font-medium">{label}</p>
              {entry.description && (
                <p className="text-sm wrap-anywhere text-muted-foreground">{entry.description}</p>
              )}
              <time dateTime={entry.occurredAt} className="text-sm text-muted-foreground">
                {formatExactTime(entry.occurredAt)}
              </time>
            </div>
          </li>
        );
      })}
    </ol>
  );
}
