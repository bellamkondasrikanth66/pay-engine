import type { Query } from '@tanstack/react-query';

import { ApiError } from '@/api/errors';

import type { Payment } from './api';
import { isInProgress } from './status';

const DELAYS_SECONDS = [1, 2, 4, 8];

const LONGEST_DELAY_SECONDS = 15;

/** About ten minutes. After that, the user can ask again. */
export const MAX_POLLS = 42;

/** How long to wait before asking for the status again, or false to stop. */
export function pollDelay(status: string | undefined, polls: number): number | false {
  // A held payment waits for a person. Asking again and again would not change that.
  if (status === undefined || !isInProgress(status) || polls >= MAX_POLLS) {
    return false;
  }
  return (DELAYS_SECONDS[polls] ?? LONGEST_DELAY_SECONDS) * 1000;
}

/** For the "refetchInterval" of a query. TanStack Query pauses it while the tab is hidden. */
export function pollPayment(query: Query<Payment>): number | false {
  const { data, dataUpdateCount, error } = query.state;
  if (error instanceof ApiError && error.retryAfter !== null) {
    return error.retryAfter * 1000;
  }
  return pollDelay(data?.status, Math.max(0, dataUpdateCount - 1));
}
