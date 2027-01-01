import { type ReactNode, useEffect, useRef } from 'react';
import { useLocation } from 'react-router';

import { Card } from '@/components/shared/Card';
import { formatExactTime } from '@/lib/dates';

import type { Run, Simulation } from '../api';
import { ExecutionLabel } from '../ExecutionLabel';
import { RunStatusBadge } from '../RunStatusBadge';
import { describeRunStatus, formatDuration } from '../status';
import { BalanceComparison } from './BalanceComparison';
import { ExpectationList } from './ExpectationList';
import { RunTimeline } from './RunTimeline';
import { ScenarioExplanation } from './ScenarioExplanation';
import { SimulationTabs } from './SimulationTabs';
import { TechnicalDetails } from './TechnicalDetails';

type RunReportProps = { run: Run; simulation: Simulation; title: string; recorded?: boolean };

/** One run: its result at the top, and everything that is known about it in three tabs. */
export function RunReport({ run, simulation, title, recorded = false }: RunReportProps) {
  const { balances, expectations, notes } = run.evidence;
  return (
    <section aria-label={recorded ? 'Recording' : 'Run'}>
      <ResultSummary run={run} title={title} recorded={recorded} />
      <SimulationTabs
        panels={{
          overview: (
            <div className="grid items-start gap-4.5 lg:grid-cols-2">
              {balances.length > 0 && <BalanceComparison run={run} />}
              <ExpectationList expectations={expectations} notes={notes} />
            </div>
          ),
          details: (
            <>
              <RunTimeline run={run} />
              <TechnicalDetails run={run} recorded={recorded} />
            </>
          ),
          explanation: <ScenarioExplanation simulation={simulation} />,
        }}
      />
    </section>
  );
}

function ResultSummary({ run, title, recorded }: { run: Run; title: string; recorded: boolean }) {
  const { label, text } = describeRunStatus(run.status);
  return (
    <Card aria-labelledby="result-title" className="mb-2">
      <div className="flex flex-wrap items-start justify-between gap-x-6 gap-y-3 px-4 py-4.5 sm:px-6">
        <div className="min-w-0 flex-1 basis-72">
          <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
            <FocusedHeading>{title}</FocusedHeading>
            <RunStatusBadge status={run.status} />
            {recorded && <ExecutionLabel type="RECORDED" />}
          </div>
          {/* Read out as soon as it changes, also by a screen reader that is somewhere else. */}
          <p role="status" className="mt-1.5 text-muted-foreground">
            <span className="sr-only">{label}. </span>
            {run.problem?.message ?? text}
            {run.status === 'PENDING_RECOVERY' && run.waitingFor && ` It waits for ${run.waitingFor}.`}
          </p>
        </div>
        <dl className="flex gap-8 text-sm">
          <div>
            <dt className="text-muted-foreground">Started</dt>
            <dd className="font-medium tabular-nums">{formatExactTime(run.createdAt)}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Duration</dt>
            <dd className="font-medium tabular-nums">
              {run.durationMs === null ? 'Running' : formatDuration(run.durationMs)}
            </dd>
          </div>
        </dl>
      </div>
    </Card>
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
