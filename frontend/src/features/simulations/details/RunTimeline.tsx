import { ChevronRightIcon, LoaderCircleIcon } from 'lucide-react';
import { createElement, useId, useState } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { Button } from '@/components/ui/button';
import { formatPreciseTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { Run } from '../api';
import { readTimeline, type TimelineEntry, type TimelineGroup } from '../evidence/timeline';
import { iconOfService } from '../flow/icons';
import { TONES } from '../flow/tones';
import { formatElapsed, isFinished } from '../status';

/** Only what the services have confirmed, with their own times. */
export function RunTimeline({ run }: { run: Run }) {
  const groups = readTimeline(run);
  const finished = isFinished(run.status);
  // By position, because the same name can appear twice. New groups are only added at the end.
  const [changed, setChanged] = useState<Record<number, boolean>>({});
  const isOpen = (index: number) =>
    changed[index] ?? (groups[index]?.name !== 'Preparation' || index === groups.length - 1);
  const allOpen = groups.every((_, index) => isOpen(index));
  return (
    <Card aria-labelledby="timeline-title">
      <CardHeader
        title="Execution timeline"
        id="timeline-title"
        description="Every event comes from the records of the service that is named"
      >
        <Button
          variant="outline"
          size="sm"
          onClick={() => setChanged(Object.fromEntries(groups.map((_, index) => [index, !allOpen])))}
        >
          {allOpen ? 'Collapse all' : 'Expand all'}
        </Button>
      </CardHeader>
      <div className="divide-y border-t">
        {groups.map((group, index) => (
          <Group
            key={index}
            group={group}
            start={run.createdAt}
            open={isOpen(index)}
            onToggle={() => setChanged({ ...changed, [index]: !isOpen(index) })}
          />
        ))}
      </div>
      {!finished && (
        <p className="flex items-center gap-3 border-t px-4 py-3.5 text-muted-foreground sm:px-6">
          <LoaderCircleIcon className="size-4 shrink-0 animate-spin" aria-hidden="true" />
          {run.waitingFor ? `Waiting for ${run.waitingFor}` : 'In progress'}
        </p>
      )}
      <p className="border-t bg-muted/60 px-4 py-3 text-sm text-muted-foreground sm:px-6">
        Each service uses its own clock. Differences of a few milliseconds between two services do not prove
        which event came first.
      </p>
    </Card>
  );
}

type GroupProps = { group: TimelineGroup; start: string; open: boolean; onToggle: () => void };

function Group({ group: { name, entries }, start, open, onToggle }: GroupProps) {
  const id = useId();
  const [first] = entries;
  return (
    <section>
      <h3>
        <button
          type="button"
          aria-expanded={open}
          aria-controls={id}
          onClick={onToggle}
          className="focus-ring flex w-full items-center gap-2 rounded-sm px-4 py-3 text-left hover:bg-muted/60 sm:px-6"
        >
          <ChevronRightIcon
            className={cn('size-4 shrink-0 text-muted-foreground transition-transform', open && 'rotate-90')}
            aria-hidden="true"
          />
          <span className="font-medium">{name}</span>
          <span className="text-sm whitespace-nowrap text-muted-foreground">
            {entries.length} {entries.length === 1 ? 'event' : 'events'}
          </span>
          <span className="ml-auto text-sm whitespace-nowrap text-muted-foreground tabular-nums">
            {first && formatElapsed(start, first.at)}
          </span>
        </button>
      </h3>
      <ol id={id} hidden={!open} className="px-4 pt-1 pb-4 sm:px-6">
        {entries.map((entry, index) => (
          <Entry key={index} entry={entry} start={start} last={index === entries.length - 1} />
        ))}
      </ol>
    </section>
  );
}

function Entry({ entry, start, last }: { entry: TimelineEntry; start: string; last: boolean }) {
  const { title, detail, source, at, tone } = entry;
  const { icon: Badge, label, tile, badge } = TONES[tone];
  return (
    <li className="relative flex gap-3.5 pb-4 last:pb-0">
      {!last && <span aria-hidden="true" className="absolute top-8 bottom-0 left-4 w-px bg-border" />}
      <span
        className={cn('relative flex size-8 shrink-0 items-center justify-center rounded-lg border', tile)}
      >
        {createElement(iconOfService(source), { className: 'size-4', 'aria-hidden': true })}
        {Badge && (
          <span
            className={cn(
              'absolute -right-1 -bottom-1 flex size-3.75 items-center justify-center rounded-full ring-2 ring-card',
              badge,
            )}
          >
            <Badge className="size-2.25" strokeWidth={3} aria-hidden="true" />
          </span>
        )}
      </span>
      <div className="min-w-0 flex-1">
        <div className="flex justify-between gap-4">
          <p className={cn('min-w-0 wrap-anywhere', tone === 'idle' ? '' : 'font-medium')}>
            {title}
            {label && <span className="sr-only"> ({label})</span>}
          </p>
          <span className="shrink-0 text-sm leading-6 text-muted-foreground tabular-nums">
            {formatElapsed(start, at)}
          </span>
        </div>
        {detail && <p className="text-sm wrap-anywhere text-subtle-foreground">{detail}</p>}
        <p className="text-sm text-muted-foreground">
          {source} ·{' '}
          <time dateTime={at} className="whitespace-nowrap tabular-nums">
            {formatPreciseTime(at)}
          </time>
        </p>
      </div>
    </li>
  );
}
