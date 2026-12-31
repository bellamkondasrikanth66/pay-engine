import { describe, expect, it } from 'vitest';

import { ApiError } from '@/api/errors';
import { createAccounts, createPayments, uuid } from '@/test/gateway/data';

import { paymentSchema } from './api';
import { checkAccounts, paymentFormSchema, toRequest } from './create/form';
import { countFilters, paymentsPath, readFilters, toQuery, writeFilters } from './filters';
import { considerEarlierAttempts, fromError } from './outcome';
import { MAX_POLLS, pollDelay } from './polling';
import { describePaymentStatus, isInProgress, PAYMENT_STATUSES } from './status';

const [alex, olivia, , , , frozen, withoutWallet] = createAccounts().accounts;

describe('what is certain after an error', () => {
  const error = (status: number, problem: object = {}) =>
    new ApiError('problem', 'Because.', { status, problem });
  const kindOf = (reason: unknown) => fromError(reason, 'payment', paymentSchema).kind;
  const payment = createPayments()[0];

  it.each([
    ['a rejected payment', error(422, { code: 'INSUFFICIENT_FUNDS', payment }), 'refused'],
    ['a payment that failed because of a service', error(503, { payment }), 'refused'],
    ['a refusal without a payment', error(422, { code: 'X' }), 'refused'],
    ['wrong input', error(400, { errors: [] }), 'invalid'],
    ['too many requests', error(429), 'not-sent'],
    ['a payment that was never submitted', error(503, { outcome: 'NOT_PERFORMED' }), 'not-sent'],
    ['an outcome that the gateway does not know', error(504, { outcome: 'UNKNOWN' }), 'unknown'],
    ['a key that belongs to something else', error(409, { code: 'IDEMPOTENCY_CONFLICT' }), 'unknown'],
    ['an unexpected error', error(500), 'unknown'],
    ['a gateway timeout', error(504), 'unknown'],
    ['a broken connection', new ApiError('network', 'x'), 'unknown'],
    ['no answer in time', new ApiError('timeout', 'x'), 'unknown'],
    ['an answer that makes no sense', new ApiError('invalid-response', 'x', { status: 201 }), 'unknown'],
    ['a defect', new Error('x'), 'unknown'],
  ])('%s', (_, reason, kind) => {
    expect(kindOf(reason)).toBe(kind);
  });

  it('does not trust "not performed" after an attempt without an answer', () => {
    const notSent = fromError(error(429), 'payment', paymentSchema);
    expect(considerEarlierAttempts(notSent, 'payment').kind).toBe('unknown');
    const refused = fromError(error(422, { payment }), 'payment', paymentSchema);
    expect(considerEarlierAttempts(refused, 'payment')).toBe(refused);
  });
});

describe('following a payment', () => {
  it('asks less and less often, and then stops', () => {
    expect([0, 1, 2, 3, 4, 20].map((polls) => pollDelay('PROCESSING', polls))).toEqual([
      1000, 2000, 4000, 8000, 15_000, 15_000,
    ]);
    expect(pollDelay('PROCESSING', MAX_POLLS)).toBe(false);
  });

  it.each(['FRAUD_REVIEW', 'MANUAL_REVIEW', 'COMPLETED', 'REJECTED', 'FAILED', 'REFUNDED'])(
    'does not ask again for %s',
    (status) => {
      expect(pollDelay(status, 0)).toBe(false);
    },
  );
});

describe('statuses', () => {
  it('has a label for each of them, and shows unknown ones', () => {
    expect(PAYMENT_STATUSES.every((status) => describePaymentStatus(status).explanation)).toBe(true);
    expect(describePaymentStatus('ON_THE_MOON').label).toBe('On the moon');
    expect(isInProgress('ON_THE_MOON')).toBe(false);
  });

  it('does not reveal why a payment is held', () => {
    expect(describePaymentStatus('FRAUD_REVIEW').explanation).not.toMatch(/fraud|risk|rule|score/i);
  });
});

describe('the payment form', () => {
  const input = { source: alex!, destination: olivia!, amount: '1,250', description: ' Rent ' };
  const messages = (changes: object) =>
    paymentFormSchema.safeParse({ ...input, ...changes }).error?.issues.map(({ path }) => path[0]);

  it('sends exact text', () => {
    expect(toRequest(paymentFormSchema.parse(input))).toEqual({
      sourceAccountId: alex!.id,
      destinationAccountId: olivia!.id,
      amount: '1250.00',
      currency: 'USD',
      description: 'Rent',
    });
    expect(toRequest(paymentFormSchema.parse({ ...input, description: ' ' }))).not.toHaveProperty(
      'description',
    );
  });

  it.each([
    ['a missing payer', { source: null }, ['source']],
    ['two mistakes', { destination: null, amount: '' }, ['destination', 'amount']],
    ['a payment to the same account', { destination: alex }, ['destination']],
    ['fractions of a cent', { amount: '1.234' }, ['amount']],
    ['a long description', { description: 'x'.repeat(256) }, ['description']],
    ['control characters', { description: 'a\u0007b' }, ['description']],
  ])('finds %s', (_, changes, fields) => {
    expect(messages(changes)).toEqual(fields);
  });

  it('checks the accounts against the last known balances', () => {
    const wallet = (balance: string) => ({
      kind: 'available' as const,
      balance: { accountId: alex!.id, balance, currency: 'USD', updatedAt: '' },
    });
    const draft = paymentFormSchema.parse(input);
    const fields = (changes: object, state: Parameters<typeof checkAccounts>[1]) =>
      checkAccounts({ ...draft, ...changes }, state).map(({ field }) => field);

    expect(fields({}, () => wallet('1250.00'))).toEqual([]);
    expect(fields({}, () => wallet('1249.99'))).toEqual(['amount']);
    expect(fields({ destination: frozen }, () => wallet('9999.00'))).toEqual(['destination']);
    expect(
      fields({ source: withoutWallet }, (id) =>
        id === withoutWallet!.id ? { kind: 'missing' } : wallet('1.00'),
      ),
    ).toEqual(['source']);
    expect(fields({}, () => ({ kind: 'opening' }))).toEqual(['source', 'destination']);
    // Nobody can say that an amount is too high if the balance is not known.
    expect(fields({}, () => ({ kind: 'unavailable' }))).toEqual([]);
  });
});

describe('filters in the address', () => {
  const read = (address: string) => readFilters(new URLSearchParams(address));

  it('survives a reload', () => {
    const address = `q=alex&status=COMPLETED%2CREFUNDED&account=${uuid(1, 1)}&from=2026-12-01&to=2026-12-30&min=5.00&max=10.00&page=3`;
    expect(writeFilters(read(address)).toString()).toBe(address);
    expect(countFilters(read(address))).toBe(5);
  });

  it('ignores what nobody could have chosen', () => {
    expect(countFilters(read('status=X&account=1&from=yesterday&min=-5&page=-1'))).toBe(0);
    expect(read('page=0').page).toBe(0);
  });

  it('includes the whole last day', () => {
    const { from, to } = toQuery(read('from=2026-12-30&to=2026-12-30'));
    expect(to!.getTime() - from!.getTime()).toBe(86_400_000);
  });

  it('links to a filtered list', () => {
    expect(paymentsPath({})).toBe('/payments');
    expect(
      paymentsPath({ statuses: ['FAILED'], from: new Date(2026, 11, 1), to: new Date(2026, 11, 31) }),
    ).toBe('/payments?status=FAILED&from=2026-12-01&to=2026-12-30');
  });
});
