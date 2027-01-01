import {
  CircleCheckIcon,
  CircleHelpIcon,
  CircleXIcon,
  HourglassIcon,
  LoaderCircleIcon,
  type LucideIcon,
} from 'lucide-react';
import { type ReactNode, useEffect, useRef } from 'react';
import { useLocation } from 'react-router';

import { Card } from '@/components/shared/Card';
import type { Tone } from '@/components/shared/StatusBadge';
import { formatDateTime, formatExactTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { Run } from '../api';
import { type Metric, readMetrics, summarize } from '../evidence/results';
import { ExecutionLabel } from '../ExecutionLabel';
import { RunStatusBadge } from '../RunStatusBadge';
import { describeRunStatus, formatDuration, isFinished } from '../status';

const ICONS: Record<string, LucideIcon> = {
  PASSED: CircleCheckIcon,
  FAILED: CircleXIcon,
  INCONCLUSIVE: CircleHelpIcon,
  PENDING_RECOVERY: HourglassIcon,
};

const TINTS: Record<Tone, string> = {
  success: 'bg-success-tint text-success',
  warning: 'bg-warning-tint text-warning',
  error: 'bg-destructive-tint text-destructive',
  info: 'bg-info-tint text-info-text',
  neutral: 'bg-muted text-muted-foreground',
};

type ResultSummaryProps = { run: Run; title: string; recorded: boolean };

/** How the run ended, in a sentence and a few numbers. Everything comes from its evidence. */
export function ResultSummary({ run, title, recorded }: ResultSummaryProps) {
  const { label, tone } = describeRunStatus(run.status);
  const finished = isFinished(run.status);
  const metrics = readMetrics(run);
  const Icon = ICONS[run.status] ?? LoaderCircleIcon;
  return (
    <Card aria-labelledby="result-title" className="mb-2 overflow-hidden">
      <div className="flex flex-wrap items-center gap-x-8 gap-y-3 px-4 py-4 sm:px-6">
        <div className="flex min-w-0 flex-1 basis-80 gap-3.5">
          <span
            className={cn(
              'flex size-10 shrink-0 items-center justify-center rounded-full max-sm:hidden',
              TINTS[tone],
            )}
          >
            <Icon
              className={cn('size-5', !finished && Icon === LoaderCircleIcon && 'animate-spin')}
              aria-hidden="true"
            />
          </span>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
              <FocusedHeading>{title}</FocusedHeading>
              <RunStatusBadge status={run.status} />
              {recorded && <ExecutionLabel type="RECORDED" />}
            </div>
            {/* Read out as soon as it changes, also by a screen reader that is somewhere else. */}
            <p role="status" className="mt-1 max-w-3xl">
              <span className="sr-only">{label}. </span>
              {summarize(run)}
            </p>
          </div>
        </div>
        <dl className="flex gap-8 text-sm">
          <div>
            <dt className="text-muted-foreground">Started</dt>
            <dd className="font-medium tabular-nums" title={formatExactTime(run.createdAt)}>
              {formatDateTime(run.createdAt)}
            </dd>
          </div>
          {!metrics.some(({ label: name }) => name === 'Duration') && (
            <div>
              <dt className="text-muted-foreground">Duration</dt>
              <dd className="font-medium tabular-nums">
                {run.durationMs === null ? 'In progress' : formatDuration(run.durationMs)}
              </dd>
            </div>
          )}
        </dl>
      </div>
      <SimulationMetrics metrics={metrics} finished={finished} />
    </Card>
  );
}

const VALUES: Record<Tone, string> = {
  success: 'text-success-text',
  warning: 'text-warning-text',
  error: 'text-destructive-text',
  info: 'text-info-text',
  neutral: '',
};

function SimulationMetrics({ metrics, finished }: { metrics: Metric[]; finished: boolean }) {
  return (
    <dl
      aria-label="Key figures"
      className={cn(
        // The gaps show the colour behind them, which makes the lines between the cells.
        'grid grid-cols-2 gap-px border-t bg-border',
        metrics.length === 4 ? 'sm:grid-cols-4' : 'sm:grid-cols-5',
      )}
    >
      {metrics.map(({ label, value, tone = 'neutral', note }) => (
        <div
          key={label}
          className="flex flex-col justify-between bg-card px-4 py-3 last:odd:col-span-2 sm:px-3.5 sm:last:odd:col-span-1 lg:px-6"
        >
          <dt className="text-sm text-muted-foreground">
            {label}
            {note && <span className="block text-xs">{note}</span>}
          </dt>
          {value === null ? (
            <dd className="mt-0.5 leading-7 text-muted-foreground">
              {finished ? 'Not available' : 'Not known yet'}
            </dd>
          ) : (
            <dd
              className={cn(
                'mt-0.5 text-lg leading-7 font-semibold tracking-[-0.02em] whitespace-nowrap tabular-nums lg:text-xl',
                VALUES[tone],
              )}
            >
              {value}
            </dd>
          )}
        </div>
      ))}
    </dl>
  );
}

/** Takes the focus after the visitor has started the run, because the dialog with the button is gone. */
function FocusedHeading({ children }: { children: ReactNode }) {
  const state: unknown = useLocation().state;
  const started = typeof state === 'object' && state !== null && 'started' in state;
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (started) {
      // The dialog gives the focus back to its button first.
      const timer = window.setTimeout(() => heading.current?.focus(), 50);
      return () => window.clearTimeout(timer);
    }
  }, [started]);
  return (
    <h2
      ref={heading}
      id="result-title"
      tabIndex={-1}
      className="text-lg leading-6 font-semibold tracking-[-0.02em] outline-none"
    >
      {children}
    </h2>
  );
}
