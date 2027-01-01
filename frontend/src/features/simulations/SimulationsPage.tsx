import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';

import { Card } from '@/components/shared/Card';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { cn } from '@/lib/utils';

import type { Catalog, Category } from './api';
import { whyNothingCanStart } from './availability';
import { catalogQuery, runListQuery } from './queries';
import { RecentRuns } from './RecentRuns';
import { SimulationCard } from './SimulationCard';
import { isFeatured } from './scenarios';
import { CATEGORIES } from './status';
import { runPath } from './useStartSimulation';

/** How often the page looks whether an unfinished run has ended. */
const REFRESH_MS = 5_000;

export function SimulationsPage() {
  const { data, error, refetch, isFetching } = useQuery({
    ...catalogQuery,
    refetchInterval: ({ state }) => (state.data?.unfinishedRunId ? REFRESH_MS : false),
  });
  return (
    <>
      <PageHeader
        title="Simulation Lab"
        description="Explore how payment systems handle concurrency, fraud, failures and financial recovery."
      />
      <Notice className="mb-5">
        <p>Simulations use isolated virtual accounts and do not affect your demo balances.</p>
      </Notice>
      {data ? (
        <Lab catalog={data} />
      ) : error ? (
        <Card>
          <ErrorState
            title="The simulations could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        </Card>
      ) : (
        <LoadingPage />
      )}
    </>
  );
}

function Lab({ catalog }: { catalog: Catalog }) {
  const [params, setParams] = useSearchParams();
  const chosen = CATEGORIES.find(({ value }) => toParam(value) === params.get('category'))?.value ?? null;
  const visible = catalog.simulations
    .filter(({ category }) => chosen === null || category === chosen)
    // The order of the service, with the most important ones at the top.
    .sort((one, other) => Number(isFeatured(other.id)) - Number(isFeatured(one.id)));
  const reason = whyNothingCanStart(catalog);

  const choose = (category: Category | null) =>
    setParams(category === null ? {} : { category: toParam(category) }, { replace: true });

  return (
    <>
      {reason && (
        <Notice kind={catalog.unfinishedRunId ? 'info' : 'warning'} className="mb-5">
          <p>{reason}</p>
          {catalog.unfinishedRunId && <UnfinishedRun id={catalog.unfinishedRunId} />}
        </Notice>
      )}
      <div role="group" aria-label="Category" className="mb-4.5 flex flex-wrap gap-2">
        <FilterButton active={chosen === null} onClick={() => choose(null)}>
          All scenarios
        </FilterButton>
        {CATEGORIES.map(({ value, label }) => (
          <FilterButton key={value} active={chosen === value} onClick={() => choose(value)}>
            {label}
          </FilterButton>
        ))}
      </div>
      <h2 className="sr-only">Scenarios</h2>
      <ul aria-label="Scenarios" className="mb-6 grid gap-4.5 sm:grid-cols-2 lg:grid-cols-3">
        {visible.map((simulation) => (
          <li key={simulation.id} className="grid">
            <SimulationCard simulation={simulation} blocked={reason !== null} />
          </li>
        ))}
      </ul>
      <RecentRuns used={catalog.usedRuns} max={catalog.maxRuns} />
    </>
  );
}

/** Its name is in the list of runs, where an unfinished one is always the newest. */
function UnfinishedRun({ id }: { id: string }) {
  const { data } = useQuery(runListQuery(0, 5));
  const run = data?.content.find((candidate) => candidate.id === id);
  return run ? (
    <Link to={runPath(run)} className="focus-ring rounded-sm font-medium text-brand-text hover:underline">
      View {run.title}
    </Link>
  ) : null;
}

const toParam = (category: Category) => category.toLowerCase().replaceAll('_', '-');

type FilterButtonProps = { active: boolean; onClick: () => void; children: string };

function FilterButton({ active, onClick, children }: FilterButtonProps) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cn(
        'focus-ring inline-flex h-9 items-center rounded-lg border px-3 text-sm font-medium transition-colors',
        active
          ? 'border-primary bg-brand-tint text-brand-text'
          : 'bg-card text-muted-foreground hover:bg-muted hover:text-foreground',
      )}
    >
      {children}
    </button>
  );
}
