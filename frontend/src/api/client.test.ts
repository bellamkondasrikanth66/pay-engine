import * as z from 'zod';
import { describe, expect, it, vi } from 'vitest';

import { FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { stubGateway } from '@/test/render';

import { get, post, serialize } from './client';
import { ApiError } from './errors';
import { readRetryDelay, shouldRetryRead } from './queryClient';
import { money } from './schemas';

const schema = z.object({ amount: money });

async function errorOf(promise: Promise<unknown>): Promise<ApiError> {
  const error: unknown = await promise.catch((reason: unknown) => reason);
  expect(error).toBeInstanceOf(ApiError);
  return error as ApiError;
}

describe('the API client', () => {
  it('sends reads without headers that need a permission of the gateway first', async () => {
    const gateway = stubGateway(
      new FakeGateway().on('GET', '/x', () => ({ status: 200, body: { amount: '1.00' } })),
    );
    await expect(get(schema, '/x')).resolves.toEqual({ amount: '1.00' });
    expect(Object.keys(gateway.requests[0]!.headers)).toEqual(['accept']);
  });

  it('sends writes with their key and a correlation ID', async () => {
    const gateway = stubGateway(
      new FakeGateway().on('POST', '/x', () => ({
        status: 200,
        body: { amount: '1.00' },
        headers: { 'Idempotent-Replayed': 'true' },
      })),
    );
    const answer = await post(schema, '/x', { body: { a: 'b' }, idempotencyKey: 'key-1' });
    expect(answer).toMatchObject({ status: 200, replayed: true });
    const { headers, body } = gateway.requests[0]!;
    expect(headers['idempotency-key']).toBe('key-1');
    expect(headers['x-correlation-id']).toMatch(/^[0-9a-f-]{36}$/);
    expect(body).toEqual({ a: 'b' });
  });

  it('explains an error with the words of the service', async () => {
    stubGateway(new FakeGateway().on('GET', '/x', () => problem(404, 'NOT_THERE', 'It does not exist.')));
    const error = await errorOf(get(schema, '/x'));
    expect(error).toMatchObject({
      status: 404,
      code: 'NOT_THERE',
      message: 'It does not exist.',
      isTemporary: false,
    });
    expect(error.correlationId).toBeTruthy();
  });

  it('understands how long to wait after too many requests', async () => {
    stubGateway(
      new FakeGateway().on('GET', '/x', () => ({
        ...problem(429, 'RATE_LIMITED', 'Too many requests.'),
        headers: { 'Retry-After': '7' },
      })),
    );
    expect(await errorOf(get(schema, '/x'))).toMatchObject({ isRateLimited: true, retryAfter: 7 });
  });

  it('copes with an error that is not JSON', async () => {
    vi.stubGlobal('fetch', async () => new Response('<h1>Bad gateway</h1>', { status: 502 }));
    expect(await errorOf(get(schema, '/x'))).toMatchObject({ status: 502, isTemporary: true });
  });

  it('refuses an answer that breaks the contract', async () => {
    stubGateway(new FakeGateway().on('GET', '/x', () => ({ status: 200, body: { amount: 1.5 } })));
    expect(await errorOf(get(schema, '/x'))).toMatchObject({ kind: 'invalid-response', isTemporary: false });
  });

  it('tells a broken connection from an answer', async () => {
    stubGateway(new FakeGateway().on('POST', '/x', () => 'no-answer'));
    const error = await errorOf(post(schema, '/x', { body: {} }));
    expect(error).toMatchObject({ kind: 'network', status: null });
    expect(error.correlationId).toBeTruthy();
  });

  it('gives up after a while', async () => {
    const expired = new AbortController();
    vi.spyOn(AbortSignal, 'timeout').mockReturnValue(expired.signal);
    vi.stubGlobal(
      'fetch',
      (_: string, { signal }: RequestInit) =>
        new Promise((_resolve, reject) => {
          signal?.addEventListener('abort', () => reject(signal.reason as Error));
          expired.abort();
        }),
    );
    expect(await errorOf(post(schema, '/x', { body: {} }))).toMatchObject({ kind: 'timeout' });
  });

  it('writes dates in UTC and repeats a parameter for each value', () => {
    expect(serialize({ status: ['A', 'B'], from: new Date(0), empty: '', none: undefined, page: 0 })).toBe(
      '?status=A&status=B&from=1970-01-01T00%3A00%3A00.000Z&page=0',
    );
    expect(serialize({ a: undefined })).toBe('');
  });
});

describe('repeating reads', () => {
  const failure = (status: number, retryAfter?: number) =>
    new ApiError('problem', 'x', { status, retryAfter });

  it('repeats only what can succeed later, and only twice', () => {
    expect(shouldRetryRead(0, failure(503))).toBe(true);
    expect(shouldRetryRead(1, new ApiError('network', 'x'))).toBe(true);
    expect(shouldRetryRead(2, failure(503))).toBe(false);
    expect(shouldRetryRead(0, failure(404))).toBe(false);
    expect(shouldRetryRead(0, failure(500))).toBe(false);
    expect(shouldRetryRead(0, new Error('a defect'))).toBe(false);
  });

  it('waits as long as the gateway asks for, unless that is too long', () => {
    expect(readRetryDelay(0, failure(429, 3))).toBeGreaterThanOrEqual(3000);
    expect(readRetryDelay(1, failure(503))).toBe(2000);
    expect(shouldRetryRead(0, failure(429, 3))).toBe(true);
    expect(shouldRetryRead(0, failure(429, 60))).toBe(false);
  });
});
