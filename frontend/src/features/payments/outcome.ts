import type { Answer } from '@/api/client';
import { ApiError } from '@/api/errors';
import type * as z from '@/lib/zod';

/**
 * What is certain after a payment or refund was submitted. The important difference is between
 * "nothing happened" and "nobody knows yet". The second one must never look like a failure.
 */
export type Outcome<T> =
  /** Stored by the payment service. The status of the resource says whether it is finished. */
  | { kind: 'stored'; resource: T; replayed: boolean }
  /** Rejected or failed for good, and no money moved. A new attempt needs a new key. */
  | { kind: 'refused'; resource: T | null; code: string | null; message: string }
  /** The input was wrong and nothing was stored. */
  | { kind: 'invalid'; message: string; fields: { field: string; message: string }[] }
  /** The request was never processed. It can be sent again with the same key. */
  | { kind: 'not-sent'; message: string; retryAfter: number | null; correlationId: string | null }
  /** The money may have moved. Only a repetition with the same key can tell. */
  | { kind: 'unknown'; message: string; retryAfter: number | null; correlationId: string | null };

type ResourceName = 'payment' | 'refund';

export function fromAnswer<T>(answer: Answer<T>): Outcome<T> {
  return { kind: 'stored', resource: answer.data, replayed: answer.replayed };
}

export function fromError<T>(error: unknown, name: ResourceName, schema: z.ZodType<T>): Outcome<T> {
  const unknown = {
    kind: 'unknown',
    message: `We could not confirm this ${name} yet.`,
    retryAfter: null,
    correlationId: null,
  } as const;
  if (!(error instanceof ApiError)) {
    return unknown;
  }
  const { status, message, problem, code, retryAfter, correlationId } = error;

  // The stored resource proves that the payment service has decided, whatever the status is.
  const stored = schema.safeParse(problem[name]);
  if (stored.success) {
    return { kind: 'refused', resource: stored.data, code, message };
  }
  if (code === 'IDEMPOTENCY_CONFLICT') {
    // Something else was already submitted with this key, so "nothing happened" would be a guess.
    return { ...unknown, message: `This ${name} conflicts with an earlier request.`, correlationId };
  }
  if (problem.outcome === 'NOT_PERFORMED' || status === 429) {
    return { kind: 'not-sent', message, retryAfter, correlationId };
  }
  if (problem.outcome === undefined && status === 400) {
    return { kind: 'invalid', message, fields: problem.errors ?? [] };
  }
  if (problem.outcome === undefined && status !== null && status > 400 && status < 500 && status !== 408) {
    return { kind: 'refused', resource: null, code, message };
  }
  // Everything else: no answer, a timeout, an unexpected error or an answer that makes no sense.
  return { ...unknown, retryAfter, correlationId };
}

/**
 * "Not performed" is only about the last request. If an earlier one with the same key never got an
 * answer, that one may still have succeeded.
 */
export function considerEarlierAttempts<T>(outcome: Outcome<T>, name: ResourceName): Outcome<T> {
  if (outcome.kind !== 'not-sent') {
    return outcome;
  }
  const { retryAfter, correlationId } = outcome;
  return { kind: 'unknown', message: `We could not confirm this ${name} yet.`, retryAfter, correlationId };
}
