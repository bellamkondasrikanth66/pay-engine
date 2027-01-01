import { describe, expect, it } from 'vitest';

import { FakeSimulations } from '@/test/gateway/fakeSimulations';

import type { Run } from '../api';
import { readMetrics, summarize } from './results';

const runOf = (scenario: string, status = 'PASSED') => new FakeSimulations().add(scenario, status);

const metricsOf = (run: Run) =>
  Object.fromEntries(readMetrics(run).map(({ label, value }) => [label, value]));

describe('the metrics of a scenario', () => {
  it.each([
    [
      'duplicate-payment',
      {
        'Requests sent': '5',
        'Duplicates recognized': '4',
        'Ledger transfers': '1',
        'Amount transferred': '$100.00',
        Duration: '0.8 s',
      },
      'Five requests resulted in one payment. Only $100.00 was transferred.',
    ],
    [
      'concurrent-payments',
      {
        'Requests submitted': '5',
        'Successful payments': '2',
        'Rejected payments': '3',
        'Remaining balance': '$50.00',
        Duration: '2.1 s',
      },
      'Two of five payments succeeded and three were rejected. The paying account keeps $50.00.',
    ],
    [
      'insufficient-balance',
      {
        'Available balance': '$100.00',
        'Requested amount': '$500.00',
        Shortfall: '$400.00',
        'Amount transferred': '$0.00',
        Duration: '1.1 s',
      },
      'The payment of $500.00 was rejected because only $100.00 was available. No money was transferred.',
    ],
    [
      'high-value-payment',
      {
        'Requested amount': '$6,000.00',
        'Payment status': 'In review',
        'Ledger transfers': '0',
        'Amount transferred': '$0.00',
        Duration: '0.6 s',
      },
      'The payment of $6,000.00 is held for review. No money was transferred.',
    ],
    [
      'fraudulent-payment',
      {
        'Requested amount': '$10,000.00',
        Decision: 'Declined',
        'Ledger transfers': '0',
        'Amount transferred': '$0.00',
        Duration: '1.2 s',
      },
      'The fraud rules declined the payment of $10,000.00. No money was transferred.',
    ],
    [
      'lost-response',
      {
        'Payment amount': '$100.00',
        'Recovery status': 'Completed',
        'Ledger transfers': '1',
        'Recovery duration': '3.1 s',
        Duration: '3.8 s',
      },
      'The ledger’s response was lost, but recovery found the existing transfer. $100.00 was transferred exactly once.',
    ],
    [
      'service-outage',
      {
        'Payment amount': '$100.00',
        'Recovery attempts': '1',
        'Payment status': 'Completed',
        'Ledger transfers': '1',
        Duration: '6.6 s',
      },
      'The ledger was unavailable at first. The payment completed after one retry, and $100.00 was transferred exactly once.',
    ],
    [
      'delayed-notification',
      {
        'Payment status': 'Completed',
        'Payment duration': '0.1 s',
        'Notification delay': '5.3 s',
        'Notifications delivered': '2',
        Duration: '6.7 s',
      },
      'The payment completed without waiting. Two notifications followed 5.3 s later.',
    ],
    [
      'payment-refund',
      {
        'Original payment': '$200.00',
        'Refund amount': '$200.00',
        'Ledger postings': '2',
        'Net financial effect': '$0.00',
        Duration: '0.9 s',
      },
      '$200.00 was transferred and then refunded in full. Both accounts have their original balances again.',
    ],
    [
      'financial-integrity',
      {
        'Customer balances': '$25,000.00',
        'Funding provided': '$25,000.00',
        'Transactions examined': '29',
        Discrepancies: '0',
        'Checks passed': '18 of 18',
      },
      'No discrepancies in 21 payments and 29 ledger transactions of your workspace and your simulations.',
    ],
  ])('come from the evidence: %s', (scenario, metrics, sentence) => {
    const run = runOf(scenario);
    expect(metricsOf(run)).toEqual(metrics);
    expect(summarize(run)).toBe(sentence);
  });

  it('show what has really happened, also if it is wrong', () => {
    const run = runOf('duplicate-payment', 'FAILED');
    expect(metricsOf(run)).toMatchObject({ 'Ledger transfers': '2', 'Amount transferred': '$200.00' });
    expect(summarize(run)).toBe('1 of 8 checks failed. Ledger transfers: expected 1, found 2.');
    expect(summarize(runOf('financial-integrity', 'FAILED'))).toBe(
      '1 of 18 checks failed. Your workspace: transactions with unequal debits and credits: expected 0, found 1.',
    );
  });

  it('are unknown, and not zero, as long as there is no evidence', () => {
    for (const scenario of ['duplicate-payment', 'high-value-payment', 'payment-refund']) {
      const values = Object.values(metricsOf(runOf(scenario, 'PREPARING')));
      expect(values, scenario).toEqual([null, null, null, null, null]);
    }
    expect(metricsOf(runOf('financial-integrity', 'RUNNING')).Discrepancies).toBeNull();
  });

  it('name a transfer that is only known from the timeline, but not its amount', () => {
    const run = runOf('lost-response', 'PENDING_RECOVERY');
    expect(metricsOf(run)).toEqual({
      'Payment amount': '$100.00',
      'Recovery status': 'Confirming',
      'Ledger transfers': '1',
      'Recovery duration': null,
      Duration: null,
    });
    expect(summarize(run)).toContain('Waiting for the payment service to finish the payment.');
  });

  it('do not call an unverified result zero', () => {
    const run = runOf('insufficient-balance');
    const evidence = {
      ...run.evidence,
      expectations: run.evidence.expectations.map((check) => ({
        ...check,
        actual: 'Not verified',
        outcome: 'NOT_VERIFIED' as const,
      })),
    };
    const unverified = { ...run, status: 'INCONCLUSIVE', evidence };
    expect(metricsOf(unverified)['Amount transferred']).toBeNull();
    expect(summarize(unverified)).toMatch(/could not be fully verified/);
  });

  it('fall back to general words for a scenario or evidence that is not understood', () => {
    const run = runOf('duplicate-payment');
    expect(metricsOf({ ...run, scenarioId: 'new-scenario' })).toEqual({
      Duration: '0.8 s',
      'Checks passed': '8 of 8',
    });
    const incomplete = { ...run, evidence: { ...run.evidence, ledgerTransactions: [], expectations: [] } };
    expect(summarize(incomplete)).toBe('All verification checks passed.');
  });
});
