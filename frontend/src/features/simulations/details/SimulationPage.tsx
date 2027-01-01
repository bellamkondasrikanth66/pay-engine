import { useQuery } from '@tanstack/react-query';
import { HistoryIcon } from 'lucide-react';
import { Link, useParams, useSearchParams } from 'react-router';

import { BackLink } from '@/components/shared/BackLink';
import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { Button } from '@/components/ui/button';

import type { Catalog, Simulation } from '../api';
import { whyUnavailable } from '../availability';
import { ExecutionLabel } from '../ExecutionLabel';
import { ExpectedFlow } from '../flow/SimulationFlow';
import { catalogQuery, runListQuery } from '../queries';
import { RunButton } from '../RunButton';
import { RecordingSection, RunSection } from './RunSection';
import { ScenarioExplanation } from './ScenarioExplanation';
import { ScenarioSetup } from './ScenarioSetup';
import { SimulationTabs } from './SimulationTabs';

export function SimulationPage() {
  const { scenario = '' } = useParams();
  const { data, error, refetch, isFetching } = useQuery(catalogQuery);
  const simulation = data?.simulations.find(({ id }) => id === scenario);

  if (data && simulation) {
    return <SimulationDetails key={scenario} simulation={simulation} catalog={data} />;
  }
  if (!data && !error) {
    return <LoadingPage />;
  }
  return (
    <>
      <BackLink to="/simulations">Simulation Lab</BackLink>
      <PageHeader title="Simulation" />
      <Card>
        {data ? (
          <EmptyState title="Simulation not found">There is no simulation with this name.</EmptyState>
        ) : (
          <ErrorState
            title="The simulation could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        )}
      </Card>
    </>
  );
}

function SimulationDetails({ simulation, catalog }: { simulation: Simulation; catalog: Catalog }) {
  const { id, title, description, executionType, hasRecording, latestRun } = simulation;
  const [params] = useSearchParams();
  const recorded = hasRecording && params.get('view') === 'recording';
  const unfinished = useUnfinishedRun(catalog.unfinishedRunId, id);
  const run = recorded ? null : (params.get('run') ?? unfinished);
  const reason = whyUnavailable(simulation, catalog);

  return (
    <>
      <BackLink to="/simulations">Simulation Lab</BackLink>
      <PageHeader
        documentTitle={title}
        title={
          <span className="flex flex-wrap items-center gap-x-3.5 gap-y-1.5">
            {title}
            <ExecutionLabel type={recorded ? 'RECORDED' : executionType} className="tracking-normal" />
          </span>
        }
        description={description}
      >
        {hasRecording && !recorded && (
          <Button variant="outline" asChild>
            <Link to="?view=recording">
              <HistoryIcon aria-hidden="true" /> View recording
            </Link>
          </Button>
        )}
        <RunButton
          simulation={simulation}
          disabled={reason !== null}
          label={latestRun ? 'Run Again' : 'Run Simulation'}
        />
      </PageHeader>

      {reason && (
        <Notice className="mb-5">
          <p>{reason}</p>
        </Notice>
      )}
      {recorded ? (
        <RecordingSection simulation={simulation} />
      ) : run ? (
        <RunSection key={run} id={run} simulation={simulation} />
      ) : (
        <SimulationTabs
          panels={{
            overview: (
              <div className="grid gap-4.5">
                <ExpectedFlow simulation={simulation} />
                <ScenarioSetup simulation={simulation} showLatest />
              </div>
            ),
            details: (
              <Card>
                <EmptyState title="Nothing was executed yet">
                  The steps, checks and references of a run appear here as soon as you start one.
                </EmptyState>
              </Card>
            ),
            explanation: <ScenarioExplanation simulation={simulation} />,
          }}
        />
      )}
    </>
  );
}

/** A visitor who returns to the page sees the run that is still going on. */
function useUnfinishedRun(unfinishedRunId: string | null, scenario: string): string | null {
  const { data } = useQuery({ ...runListQuery(0, 5), enabled: unfinishedRunId !== null });
  const run = data?.content.find(({ id }) => id === unfinishedRunId);
  return run?.scenarioId === scenario ? run.id : null;
}
