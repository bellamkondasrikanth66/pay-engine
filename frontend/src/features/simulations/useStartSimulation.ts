import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useRef, useState } from 'react';
import { useNavigate } from 'react-router';

import { ApiError, describeError } from '@/api/errors';

import { type Run, startRun } from './api';
import { refreshSimulations, simulationKeys } from './queries';

const UNKNOWN =
  'PayEngine did not confirm whether the simulation has started. Trying again is safe and never starts a second one.';

/** "unknown" means that the run may have started. Only a repetition with the same key can tell. */
export type StartProblem = { kind: 'refused' | 'unknown'; message: string };

export const runPath = ({ scenarioId, id }: { scenarioId: string; id: string | null }) =>
  `/simulations/${encodeURIComponent(scenarioId)}${id ? `?run=${id}` : ''}`;

/**
 * Starts a run after the user has confirmed it, and opens it. The key stays the same until it is
 * certain what became of the request, so that trying again never starts a second run.
 */
export function useStartSimulation(scenario: string) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [starting, setStarting] = useState(false);
  const [problem, setProblem] = useState<StartProblem | null>(null);
  // State changes only with the next render. A second click can be faster than that.
  const inFlight = useRef(false);
  const unansweredKey = useRef<string | null>(null);

  /** Returns whether the run has started. */
  const start = useCallback(async (): Promise<boolean> => {
    if (inFlight.current) {
      return false;
    }
    inFlight.current = true;
    setStarting(true);
    setProblem(null);
    const repeated = unansweredKey.current !== null;
    const key = unansweredKey.current ?? crypto.randomUUID();
    unansweredKey.current = key;
    try {
      const { data } = await startRun(scenario, key);
      unansweredKey.current = null;
      client.setQueryData<Run>(simulationKeys.run(data.id ?? ''), data);
      await navigate(runPath(data), { state: { started: true } });
      return true;
    } catch (error) {
      const refused = provesThatNothingStarted(error, repeated);
      if (refused) {
        unansweredKey.current = null;
      }
      setProblem({
        kind: refused ? 'refused' : 'unknown',
        message: refused ? describeError(error) : UNKNOWN,
      });
      return false;
    } finally {
      refreshSimulations(client);
      inFlight.current = false;
      setStarting(false);
    }
  }, [client, navigate, scenario]);

  return { start, starting, problem };
}

/** @param repeated an earlier request with the same key has never been answered */
function provesThatNothingStarted(error: unknown, repeated: boolean): boolean {
  if (!(error instanceof ApiError)) {
    return false;
  }
  const { status, problem, code } = error;
  if (problem.outcome === 'NOT_PERFORMED') {
    // The gateway only speaks about the last request.
    return !repeated;
  }
  // The account service looks for the key first, so its refusal is also about the earlier request.
  const refusedWith503 = ['SIMULATION_CAPACITY_REACHED', 'SIMULATION_SERVICE_UNAVAILABLE'].includes(
    code ?? '',
  );
  return (
    refusedWith503 ||
    (problem.outcome === undefined && status !== null && status >= 400 && status < 500 && status !== 408)
  );
}
