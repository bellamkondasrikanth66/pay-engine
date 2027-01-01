import { useQuery } from '@tanstack/react-query';
import { ChevronRightIcon } from 'lucide-react';
import { useState } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Pagination } from '@/components/shared/Pagination';
import { type Column, DataTable } from '@/components/tables/DataTable';
import { RowLink } from '@/components/tables/RowLink';
import { formatDateTime } from '@/lib/dates';

import type { RunSummary } from './api';
import { runListQuery } from './queries';
import { RunStatusBadge } from './RunStatusBadge';
import { formatDuration, isFinished } from './status';
import { runPath } from './useStartSimulation';

const PAGE_SIZE = 5;

/** How often a list is asked for again while it shows an unfinished run. */
const REFRESH_MS = 5_000;

export function RecentRuns({ used, max }: { used: number; max: number }) {
  const [page, setPage] = useState(0);
  const { data, error, refetch, isFetching, isPlaceholderData } = useQuery({
    ...runListQuery(page, PAGE_SIZE),
    refetchInterval: ({ state }) =>
      state.data?.content.some(({ status }) => !isFinished(status)) ? REFRESH_MS : false,
  });
  return (
    <Card aria-labelledby="runs-title" className="overflow-hidden">
      <CardHeader title="Recent runs" id="runs-title">
        <p className="text-sm text-muted-foreground tabular-nums">
          {used} of {max} simulations used
        </p>
      </CardHeader>
      {data ? (
        data.totalElements === 0 ? (
          <EmptyState title="No runs yet" className="border-t py-8">
            Choose a scenario above. Its result will appear here.
          </EmptyState>
        ) : (
          <>
            <DataTable
              caption="Recent runs"
              columns={COLUMNS}
              rows={data.content}
              rowKey={({ id }) => id}
              stale={isPlaceholderData}
              renderCard={(run) => (
                <div className="flex items-start justify-between gap-4">
                  <div className="min-w-0">
                    <RowLink to={runPath(run)} className="font-medium">
                      {run.title}
                    </RowLink>
                    <p className="text-sm text-muted-foreground">
                      {formatDateTime(run.createdAt)}
                      {run.durationMs !== null && ` · ${formatDuration(run.durationMs)}`}
                    </p>
                  </div>
                  <RunStatusBadge status={run.status} />
                </div>
              )}
            />
            {data.totalPages > 1 && <Pagination {...data} onPageChange={setPage} label="runs" />}
          </>
        )
      ) : error ? (
        <ErrorState
          title="The runs could not be loaded"
          error={error}
          onRetry={() => void refetch()}
          retrying={isFetching}
          className="border-t"
        />
      ) : (
        <LoadingRows rows={3} />
      )}
    </Card>
  );
}

const COLUMNS: Column<RunSummary>[] = [
  {
    id: 'scenario',
    header: 'Scenario',
    cell: ({ row }) => <span className="font-medium">{row.original.title}</span>,
  },
  { id: 'time', header: 'Execution time', cell: ({ row }) => formatDateTime(row.original.createdAt) },
  {
    id: 'duration',
    header: 'Duration',
    cell: ({ row }) => (row.original.durationMs === null ? '–' : formatDuration(row.original.durationMs)),
  },
  { id: 'result', header: 'Result', cell: ({ row }) => <RunStatusBadge status={row.original.status} /> },
  {
    id: 'details',
    header: () => <span className="sr-only">Details</span>,
    meta: { align: 'right' },
    cell: ({ row }) => (
      <RowLink
        to={runPath(row.original)}
        className="inline-flex items-center gap-1 text-sm font-medium text-brand-text"
      >
        View details <ChevronRightIcon className="size-4" aria-hidden="true" />
      </RowLink>
    ),
  },
];
