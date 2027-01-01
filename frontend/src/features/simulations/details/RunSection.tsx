import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { Link } from 'react-router';

import { ApiError } from '@/api/errors';
import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { Button } from '@/components/ui/button';
import { formatDay } from '@/lib/dates';

import type { Simulation } from '../api';
import { recordingQuery, refreshSimulations, runQuery } from '../queries';
import { isFinished } from '../status';
import { RunReport } from './RunReport';

/** A run of this workspace. It is followed until it has a result. */
export function RunSection({ id, simulation }: { id: string; simulation: Simulation }) {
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

  if (run?.scenarioId === simulation.id) {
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
        <RunReport run={run} simulation={simulation} title={finished ? 'Result' : 'Progress'} />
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
export function RecordingSection({ simulation }: { simulation: Simulation }) {
  const { data, error, refetch, isFetching } = useQuery(recordingQuery(simulation.id));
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
  const { version, commit, environment, run } = data;
  return (
    <>
      <Notice kind="warning" title="Recorded demonstration" className="mb-4.5">
        <p>
          You are looking at an earlier test run and not at something that happens now. PayEngine {version} (
          {commit}) was recorded on {formatDay(run.createdAt)}. Environment: {environment}. Nothing of it
          exists in your workspace.{' '}
          <Link to="?" className="focus-ring rounded-sm font-medium text-brand-text hover:underline">
            Close the recording
          </Link>
        </p>
      </Notice>
      <RunReport run={run} simulation={simulation} title="Recorded result" recorded />
    </>
  );
}

const LoadingReport = () => (
  <div role="status" aria-label="Loading" className="space-y-3 p-6">
    <Skeleton className="h-6 w-40" />
    <Skeleton className="h-24 w-full" />
  </div>
);
