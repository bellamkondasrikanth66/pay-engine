import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useEffect, useRef } from 'react';
import { Link, useLocation } from 'react-router';

import { ApiError } from '@/api/errors';
import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { Button } from '@/components/ui/button';
import { formatDay, formatExactTime } from '@/lib/dates';

import type { Run } from '../api';
import { ExecutionLabel } from '../ExecutionLabel';
import { recordingQuery, refreshSimulations, runQuery } from '../queries';
import { RunStatusBadge } from '../RunStatusBadge';
import { describeRunStatus, formatDuration, isFinished } from '../status';
import { BalanceComparison } from './BalanceComparison';
import { ExpectationList } from './ExpectationList';
import { RunTimeline } from './RunTimeline';
import { TechnicalDetails } from './TechnicalDetails';

/** A run of this workspace. It is followed until it has a result. */
export function RunSection({ id, scenario }: { id: string; scenario: string }) {
  const client = useQueryClient();
  const { data: run, error, refetch, isFetching } = useQuery(runQuery(id));
  const finished = run !== undefined && isFinished(run.status);
  const wasUnfinished = useRef(false);
  useEffect(() => {
    if (finished && wasUnfinished.current) {
      refreshSimulations(client);
    }
    wasUnfinished.current = run !== undefined && !finished;
  }, [client, finished, run]);

  if (run?.scenarioId === scenario) {
    return (
      <>
        {error && !finished && (
          <Notice kind="warning" className="mb-4.5" live>
            <p>
              The latest state could not be loaded. The simulation continues without this page.{' '}
              <Button variant="link" size="link" onClick={() => void refetch()} disabled={isFetching}>
                Try again
              </Button>
            </p>
          </Notice>
        )}
        <RunReport run={run} title={finished ? 'Result' : 'Progress'} />
      </>
    );
  }
  const missing =
    run !== undefined || (error instanceof ApiError && (error.isNotFound || error.status === 400));
  return (
    <Card className="mb-4.5">
      {missing ? (
        <EmptyState title="Run not found">This workspace has no such run of this simulation.</EmptyState>
      ) : error ? (
        <ErrorState
          title="The run could not be loaded"
          error={error}
          onRetry={() => void refetch()}
          retrying={isFetching}
        />
      ) : (
        <LoadingReport />
      )}
    </Card>
  );
}

/** An earlier run from a test environment. It is always introduced as such. */
export function RecordingSection({ scenario }: { scenario: string }) {
  const { data, error, refetch, isFetching } = useQuery(recordingQuery(scenario));
  if (!data) {
    return (
      <Card className="mb-4.5">
        {error ? (
          <ErrorState
            title="The recording could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        ) : (
          <LoadingReport />
        )}
      </Card>
    );
  }
  const { version, commit, capturedOn, environment, run } = data;
  return (
    <>
      <Notice kind="warning" title="Recorded demonstration" className="mb-4.5">
        <p>
          You are looking at an earlier test run and not at something that happens now. PayEngine {version} (
          {commit}) was recorded on {formatDay(`${capturedOn}T12:00:00`)}. Environment: {environment}. Nothing
          of it exists in your workspace.{' '}
          <Link to="?" className="focus-ring rounded-sm font-medium text-brand-text hover:underline">
            Close the recording
          </Link>
        </p>
      </Notice>
      <RunReport run={run} title="Recorded result" recorded />
    </>
  );
}

const LoadingReport = () => (
  <div role="status" aria-label="Loading" className="space-y-3 p-6">
    <Skeleton className="h-6 w-40" />
    <Skeleton className="h-24 w-full" />
  </div>
);

function RunReport({ run, title, recorded = false }: { run: Run; title: string; recorded?: boolean }) {
  const { label, text } = describeRunStatus(run.status);
  const { evidence } = run;
  return (
    <section aria-label={recorded ? 'Recording' : 'Run'}>
      <Card aria-labelledby="result-title" className="mb-4.5">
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
      <div className="mb-4.5 grid items-start gap-4.5 lg:grid-cols-2">
        <RunTimeline run={run} />
        <div className="grid gap-4.5">
          {evidence.balances.length > 0 && <BalanceComparison run={run} />}
          <ExpectationList expectations={evidence.expectations} notes={evidence.notes} />
        </div>
      </div>
      <TechnicalDetails run={run} recorded={recorded} />
    </section>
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
