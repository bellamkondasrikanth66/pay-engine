import type { Catalog, Simulation } from './api';

/** Why nothing can be started at the moment, whatever the scenario is. */
export function whyNothingCanStart({ unfinishedRunId, usedRuns, maxRuns }: Catalog): string | null {
  if (unfinishedRunId) {
    return 'A simulation is still running. The next one can start as soon as it has finished.';
  }
  if (usedRuns >= maxRuns) {
    return `All ${maxRuns} simulations of this workspace are used up. Reset the demo to get a new workspace.`;
  }
  return null;
}

export const whyUnavailable = (simulation: Simulation, catalog: Catalog): string | null =>
  simulation.unavailableReason ?? whyNothingCanStart(catalog);
