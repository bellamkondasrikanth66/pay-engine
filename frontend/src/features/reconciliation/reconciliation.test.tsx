import { screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

import type { ReconciliationSummary } from './api';
import { describeResult, judge } from './verdict';

const base = new FakeGateway().reconciliation;
const quiet: ReconciliationSummary = {
  ...base,
  clean: false,
  confirmedDiscrepancies: 0,
  inconclusiveRecords: 0,
  pendingVerification: 0,
  ledger: base.ledger && { ...base.ledger, consistent: true },
};

describe('the verdict', () => {
  it.each<[string, Partial<ReconciliationSummary>, string]>([
    ['an inconsistent ledger', { ledger: { ...base.ledger!, consistent: false } }, 'error'],
    ['a confirmed discrepancy', { confirmedDiscrepancies: 1 }, 'error'],
    ['undecided records', { inconclusiveRecords: 100 }, 'warning'],
    ['records that wait', { pendingVerification: 3 }, 'warning'],
    ['no run so far', { lastSuccessfulRunAt: null, latestRunResult: null }, 'info'],
    ['no reason that is known here', {}, 'warning'],
  ])('is never an all-clear with %s', (_, changes, kind) => {
    expect(judge({ ...quiet, ...changes }).kind).toBe(kind);
  });

  it('is an all-clear only if the service says so', () => {
    expect(judge({ ...quiet, clean: true }).kind).toBe('success');
  });

  it('does not call undecided records discrepancies', () => {
    expect(judge({ ...quiet, inconclusiveRecords: 5 }).text).toContain('No discrepancy is confirmed');
    expect(describeResult('DISCREPANCIES')).toBe('Open findings');
    expect(describeResult('SOMETHING_NEW')).toBe('Something new');
  });
});

describe('the reconciliation page', () => {
  it('keeps undecided and acknowledged amounts apart from confirmed ones', async () => {
    const gateway = new FakeGateway();
    gateway.reconciliation = {
      ...quiet,
      inconclusiveRecords: 100,
      amountsUnderInvestigation: [],
      inconclusiveAmounts: [{ currency: 'USD', amount: '777.10' }],
      acknowledgedExceptionAmounts: [{ currency: 'USD', amount: '555.20' }],
      acknowledgedTestArtifactAmounts: [],
    };
    renderApp('/reconciliation', gateway);
    expect(await screen.findByText('Not everything could be verified')).toBeVisible();
    expect(screen.getAllByText('$777.10')).toHaveLength(1);
    expect(screen.getAllByText('$555.20')).toHaveLength(1);
    // Their sum would describe nothing that exists.
    expect(document.body).not.toHaveTextContent('1,332.30');
    expect(document.body).not.toHaveTextContent('Payments and ledger agree');
  });

  it('offers no control and no case details', async () => {
    renderApp('/reconciliation');
    await screen.findByRole('heading', { level: 1, name: 'Reconciliation' });
    await waitFor(() => expect(document.querySelector('main')).toHaveTextContent('100'));
    expect(screen.queryByRole('button', { name: /resolve|acknowledge|run|correct|assign/i })).toBeNull();
  });

  it('does not look clean if the service does not answer', async () => {
    const gateway = new FakeGateway().on('GET', '/api/v1/reconciliation/summary', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The reconciliation service is not available.'),
    );
    renderApp('/reconciliation', gateway);
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The reconciliation service is not available.',
    );
    expect(document.body).not.toHaveTextContent('Payments and ledger agree');
  });
});
