import { useCallback, useRef, useState } from 'react';

import type { Answer } from '@/api/client';
import type * as z from '@/lib/zod';

import { considerEarlierAttempts, fromAnswer, fromError, type Outcome } from './outcome';

export type Submission<TRequest> = { key: string; createdAt: string; request: TRequest };

type SubmissionStore<TRequest> = {
  read: () => Submission<TRequest> | null;
  write: (submission: Submission<TRequest>) => boolean;
  clear: () => void;
};

type Options<TRequest, TResource> = {
  name: 'payment' | 'refund';
  schema: z.ZodType<TResource>;
  store: SubmissionStore<TRequest>;
  send: (request: TRequest, key: string) => Promise<Answer<TResource>>;
  onOutcome?: (outcome: Outcome<TResource>) => void;
};

/**
 * Submits one decision of the user, however many requests that takes.
 *
 * - The key is created when the user confirms, and it belongs to exactly this request.
 * - The key and the request are stored before anything is sent.
 * - They are kept for as long as the outcome is unknown, and forgotten as soon as it is known.
 * - Nothing is repeated without the user asking for it.
 */
export function useSubmission<TRequest, TResource>(options: Options<TRequest, TResource>) {
  const { name, schema, store, send, onOutcome } = options;
  const [pending, setPending] = useState(() => store.read());
  const [outcome, setOutcome] = useState<Outcome<TResource> | null>(null);
  const [submitting, setSubmitting] = useState(false);
  // State changes only with the next render. A second click can be faster than that.
  const inFlight = useRef(false);
  // Whether an attempt with the current key has never been answered. After a reload, nobody knows.
  const unanswered = useRef(pending !== null);

  const transmit = useCallback(
    async (submission: Submission<TRequest>) => {
      if (inFlight.current) {
        return;
      }
      inFlight.current = true;
      setSubmitting(true);
      let result: Outcome<TResource>;
      try {
        result = fromAnswer(await send(submission.request, submission.key));
      } catch (error) {
        result = fromError(error, name, schema);
      }
      if (unanswered.current) {
        result = considerEarlierAttempts(result, name);
      }
      unanswered.current = result.kind === 'unknown';
      if (result.kind !== 'unknown' && result.kind !== 'not-sent') {
        store.clear();
        setPending(null);
      }
      inFlight.current = false;
      setSubmitting(false);
      setOutcome(result);
      onOutcome?.(result);
    },
    [name, onOutcome, schema, send, store],
  );

  /** For a new decision of the user. */
  const submit = useCallback(
    (request: TRequest) => {
      if (inFlight.current) {
        return;
      }
      const submission = { key: crypto.randomUUID(), createdAt: new Date().toISOString(), request };
      unanswered.current = false;
      store.write(submission);
      setPending(submission);
      void transmit(submission);
    },
    [store, transmit],
  );

  /** Sends the unchanged request with its own key again. This never creates a second payment. */
  const repeat = useCallback(() => {
    if (pending) {
      void transmit(pending);
    }
  }, [pending, transmit]);

  /** Forgets the request and its key. Something else then needs a new key. */
  const discard = useCallback(() => {
    unanswered.current = false;
    store.clear();
    setPending(null);
    setOutcome(null);
  }, [store]);

  return { pending, outcome, submitting, submit, repeat, discard };
}
