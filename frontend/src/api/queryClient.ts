import { QueryClient } from '@tanstack/react-query';

import { ApiError } from './errors';

const MAX_RETRIES = 2;

/** Above this, it is better to tell the user than to let them look at a loading page. */
const LONGEST_WAIT_SECONDS = 10;

/** Repeats reads that can succeed later. An error such as 404 would only come again. */
export function shouldRetryRead(failures: number, error: unknown): boolean {
  if (!(error instanceof ApiError) || !error.isTemporary || failures >= MAX_RETRIES) {
    return false;
  }
  return error.retryAfter === null || error.retryAfter <= LONGEST_WAIT_SECONDS;
}

export function readRetryDelay(failures: number, error: unknown): number {
  const requested = error instanceof ApiError ? error.retryAfter : null;
  return requested === null ? 1000 * 2 ** failures : requested * 1000 + 250;
}

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 15_000,
        retry: shouldRetryRead,
        retryDelay: readRetryDelay,
      },
      // A payment that is sent twice is a decision, never an automatism.
      mutations: { retry: false },
    },
  });
}
