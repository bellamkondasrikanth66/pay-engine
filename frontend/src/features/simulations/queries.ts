import { keepPreviousData, type QueryClient, queryOptions } from '@tanstack/react-query';

import { getCatalog, getRecording, getRun, searchRuns } from './api';
import { pollRun } from './polling';

export const simulationKeys = {
  catalog: ['simulations', 'catalog'] as const,
  lists: ['simulations', 'runs'] as const,
  run: (id: string) => ['simulations', 'run', id] as const,
};

export const catalogQuery = queryOptions({
  queryKey: simulationKeys.catalog,
  queryFn: ({ signal }) => getCatalog(signal),
});

export const runListQuery = (page: number, size: number) =>
  queryOptions({
    queryKey: [...simulationKeys.lists, page, size],
    queryFn: ({ signal }) => searchRuns(page, size, signal),
    placeholderData: keepPreviousData,
  });

/** Follows a run until it has a result or has taken too long. */
export const runQuery = (id: string) =>
  queryOptions({
    queryKey: simulationKeys.run(id),
    queryFn: ({ signal }) => getRun(id, signal),
    refetchInterval: pollRun,
  });

export const recordingQuery = (scenario: string) =>
  queryOptions({
    queryKey: ['simulations', 'recording', scenario],
    queryFn: ({ signal }) => getRecording(scenario, signal),
    staleTime: Infinity,
  });

/** After a run has started or finished. */
export function refreshSimulations(client: QueryClient) {
  void client.invalidateQueries({ queryKey: simulationKeys.catalog });
  void client.invalidateQueries({ queryKey: simulationKeys.lists });
}
