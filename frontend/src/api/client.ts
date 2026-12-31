import { parseExactJson } from '@/lib/json';
import * as z from '@/lib/zod';

import { currentAccess, reportRefusal } from './access';
import { ApiError, toApiError } from './errors';

type QueryValue = string | number | boolean | Date | null | undefined;

export type Query = Record<string, QueryValue | readonly QueryValue[]>;

type ReadOptions = { query?: Query; signal?: AbortSignal };

type WriteOptions = { body?: unknown; idempotencyKey?: string };

export type Answer<T> = {
  data: T;
  status: number;
  /** An earlier request with the same idempotency key had already been processed. */
  replayed: boolean;
};

const READ_TIMEOUT_MS = 15_000;

/** Longer than the gateway waits for a payment, so its answer about the outcome arrives first. */
const WRITE_TIMEOUT_MS = 30_000;

export async function get<T>(schema: z.ZodType<T>, path: string, options: ReadOptions = {}): Promise<T> {
  const answer = await send(
    schema,
    `${path}${serialize(options.query)}`,
    { method: 'GET' },
    {
      timeout: READ_TIMEOUT_MS,
      signal: options.signal,
    },
  );
  return answer.data;
}

/** Sends once. The caller decides what an error means, because a payment may have been made. */
export function post<T>(schema: z.ZodType<T>, path: string, options: WriteOptions): Promise<Answer<T>> {
  return write(schema, 'POST', path, options);
}

export async function remove(path: string): Promise<void> {
  await write(z.undefined(), 'DELETE', path, {});
}

export function patch<T>(schema: z.ZodType<T>, path: string): Promise<Answer<T>> {
  return write(schema, 'PATCH', path, {});
}

function write<T>(
  schema: z.ZodType<T>,
  method: string,
  path: string,
  options: WriteOptions,
): Promise<Answer<T>> {
  // Chosen here, so that a request without an answer can be found in the logs as well.
  const headers: Record<string, string> = { 'X-Correlation-Id': crypto.randomUUID() };
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (options.idempotencyKey) {
    headers['Idempotency-Key'] = options.idempotencyKey;
  }
  const body = options.body === undefined ? undefined : JSON.stringify(options.body);
  return send(schema, path, { method, headers, body }, { timeout: WRITE_TIMEOUT_MS });
}

async function send<T>(
  schema: z.ZodType<T>,
  path: string,
  init: { method: string; headers?: Record<string, string>; body?: string },
  { timeout, signal }: { timeout: number; signal?: AbortSignal },
): Promise<Answer<T>> {
  const correlationId = init.headers?.['X-Correlation-Id'] ?? null;
  const access = currentAccess();
  const expired = AbortSignal.timeout(timeout);
  let response: Response;
  let body: string;
  try {
    // The page and the API have the same origin. Otherwise, the browser would not send the session.
    response = await fetch(path, {
      ...init,
      headers: {
        Accept: 'application/json, application/problem+json',
        ...(init.method === 'GET' ? access.readHeaders : access.writeHeaders),
        ...init.headers,
      },
      signal: AbortSignal.any([expired, access.signal, ...(signal ? [signal] : [])]),
    });
    body = await response.text();
    access.signal.throwIfAborted();
  } catch (error) {
    if (signal?.aborted || access.signal.aborted) {
      throw error; // The page no longer needs the answer.
    }
    throw expired.aborted
      ? new ApiError('timeout', 'There was no answer in time.', { correlationId })
      : new ApiError('network', 'The API gateway cannot be reached.', { correlationId });
  }

  if (!response.ok) {
    const error = toApiError(response, body, correlationId);
    reportRefusal(access, error.code);
    throw error;
  }
  return {
    data: read(schema, body, response),
    status: response.status,
    replayed: response.headers.get('Idempotent-Replayed') === 'true',
  };
}

function read<T>(schema: z.ZodType<T>, body: string, response: Response): T {
  try {
    return schema.parse(body === '' ? undefined : parseExactJson(body));
  } catch {
    throw new ApiError('invalid-response', 'The answer could not be understood.', {
      status: response.status,
      correlationId: response.headers.get('X-Correlation-Id'),
    });
  }
}

export function serialize(query: Query = {}): string {
  const params = new URLSearchParams();
  for (const [name, values] of Object.entries(query)) {
    for (const value of Array.isArray(values) ? values : [values]) {
      if (value !== null && value !== undefined && value !== '') {
        params.append(name, value instanceof Date ? value.toISOString() : String(value));
      }
    }
  }
  const text = params.toString();
  return text && `?${text}`;
}
