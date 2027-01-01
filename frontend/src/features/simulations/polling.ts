import type { Query } from '@tanstack/react-query';

import { ApiError } from '@/api/errors';

import type { Run } from './api';
import { isFinished } from './status';

/** Every second at first, and then less often. Most runs take a few seconds. */
const PHASES = [
  { polls: 30, seconds: 1 },
  { polls: 90, seconds: 3 },
  { polls: 120, seconds: 5 },
];

/** About fifteen minutes, which is longer than a run can take. After that, the user can ask again. */
export const MAX_POLLS = PHASES.reduce((sum, { polls }) => sum + polls, 0);

/** How long to wait before asking again, or false to stop. */
export function pollDelay(status: string | undefined, polls: number): number | false {
  if (status === undefined || isFinished(status)) {
    return false;
  }
  let before = 0;
  for (const phase of PHASES) {
    before += phase.polls;
    if (polls < before) {
      return phase.seconds * 1000;
    }
  }
  return false;
}

/** For the "refetchInterval" of a query. TanStack Query pauses it while the tab is hidden. */
export function pollRun(query: Query<Run>): number | false {
  const { data, dataUpdateCount, error } = query.state;
  if (error instanceof ApiError && error.retryAfter !== null) {
    return error.retryAfter * 1000;
  }
  return pollDelay(data?.status, Math.max(0, dataUpdateCount - 1));
}
