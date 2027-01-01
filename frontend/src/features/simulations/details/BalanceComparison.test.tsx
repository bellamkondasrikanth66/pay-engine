import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeSimulations } from '@/test/gateway/fakeSimulations';

import type { Run } from '../api';
import { BalanceComparison } from './BalanceComparison';

/** A finished run in which the ledger has reported these balances. */
function show(balances: [source: string, destination: string][], change: Partial<Run['evidence']> = {}) {
  const run = new FakeSimulations().add('duplicate-payment');
  render(
    <BalanceComparison
      run={{
        ...run,
        evidence: {
          ...run.evidence,
          balances: balances.map(([source, destination], index) => ({
            moment: ['Before', 'After'][index]!,
            source,
            destination,
            observedAt: run.createdAt,
          })),
          ...change,
        },
      }}
    />,
  );
  return screen.getByRole('region', { name: 'Balances' });
}

const netChange = () => screen.getByRole('row', { name: /^Net change/ });

describe('the comparison of balances', () => {
  it('shows a debit, a credit and the unchanged total', () => {
    const card = show([
      ['500.00', '0.00'],
      ['400.00', '100.00'],
    ]);
    expect(netChange()).toHaveTextContent('-$100.00+$100.00');
    expect(screen.getByText('-$100.00')).toHaveClass('text-destructive-text');
    expect(screen.getByText('+$100.00')).toHaveClass('text-success-text');
    expect(card).toHaveTextContent('Total balance preserved');
    expect(card).toHaveTextContent('$500.00 before and after');
  });

  it('never calls the total preserved if money is missing', () => {
    const card = show([
      ['500.00', '0.00'],
      ['400.00', '99.99'],
    ]);
    expect(card).toHaveTextContent('Total balance not preserved');
    expect(card).toHaveTextContent('$500.00 before, $499.99 after');
  });

  it('claims nothing if the balances were read only once', () => {
    const card = show([['500.00', '0.00']]);
    expect(card).not.toHaveTextContent(/preserved|Net change|posting/);
  });

  it('is exact to the cent for every amount', () => {
    const card = show([
      ['90071992547409.93', '0.01'],
      ['90071992547409.91', '0.03'],
    ]);
    expect(netChange()).toHaveTextContent('-$0.02+$0.02');
    expect(card).toHaveTextContent('$90,071,992,547,409.94 before and after');
  });

  it('does not say that there are no postings if nobody has looked', () => {
    const card = show(
      [
        ['500.00', '0.00'],
        ['500.00', '0.00'],
      ],
      { ledgerTransactions: [], expectations: [] },
    );
    expect(card).toHaveTextContent('Total balance preserved');
    expect(card).not.toHaveTextContent('posting');
  });
});
