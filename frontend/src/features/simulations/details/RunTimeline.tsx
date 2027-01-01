import { LoaderCircleIcon } from 'lucide-react';

import { Card, CardHeader } from '@/components/shared/Card';
import { formatPreciseTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { Run } from '../api';
import { describeRunStatus, isFinished } from '../status';

type Entry = { title: string; detail: string; source: string; at: string };

const LAB = 'Simulation Lab';

/** Only what the services have confirmed, with their own times. */
export function RunTimeline({ run }: { run: Run }) {
  const entries: Entry[] = [
    { title: 'Simulation requested', detail: '', source: LAB, at: run.createdAt },
    ...run.steps.map(({ title, detail, source, occurredAt }) => ({ title, detail, source, at: occurredAt })),
  ];
  const finished = isFinished(run.status);
  if (finished && run.completedAt) {
    const { label } = describeRunStatus(run.status);
    entries.push({ title: `Simulation finished: ${label}`, detail: '', source: LAB, at: run.completedAt });
  }
  return (
    <Card aria-labelledby="timeline-title">
      <CardHeader
        title="Timeline"
        id="timeline-title"
        description="Every step comes from the records of the service that is named"
      />
      <ol className="border-t px-4 py-5 sm:px-6">
        {entries.map(({ title, detail, source, at }, index) => (
          <li key={`${title}-${at}-${index}`} className="relative flex gap-4 pb-5 last:pb-0">
            {(index < entries.length - 1 || !finished) && (
              <span
                aria-hidden="true"
                className="absolute top-3 bottom-[-0.375rem] left-1.25 w-px bg-border"
              />
            )}
            <span
              aria-hidden="true"
              className={cn(
                'relative mt-1.5 size-2.75 shrink-0 rounded-full ring-4 ring-card',
                source === LAB ? 'bg-(--status-other)' : 'bg-primary',
              )}
            />
            <div className="min-w-0">
              <p className="font-medium">{title}</p>
              {detail && <p className="text-sm wrap-anywhere text-muted-foreground">{detail}</p>}
              <p className="text-sm text-muted-foreground">
                <time dateTime={at} className="tabular-nums">
                  {formatPreciseTime(at)}
                </time>{' '}
                · {source}
              </p>
            </div>
          </li>
        ))}
        {!finished && (
          <li className="relative flex items-center gap-4 text-muted-foreground">
            <LoaderCircleIcon
              className="relative -ml-0.5 size-4 shrink-0 animate-spin bg-card"
              aria-hidden="true"
            />
            {run.waitingFor ? `Waiting for ${run.waitingFor}` : 'In progress'}
          </li>
        )}
      </ol>
    </Card>
  );
}
