import { formatMoney, fromCents, sumMoney, toCents } from '@/lib/money';

import type { Evidence, Run } from '../api';
import { isFinished } from '../status';
import { countSteps } from './steps';

/*
 * What the evidence of a run says. Null always means "not known", which is something else than zero:
 * as long as nobody has asked the ledger, an empty list of transfers proves nothing.
 */

type Expectation = Evidence['expectations'][number];

const findCheck = (run: Run, title: string): Expectation | undefined =>
  run.evidence.expectations.find((expectation) => expectation.title === title);

/** What the services have answered to one of the checks. */
export function actualOf(run: Run, title: string): string | null {
  const check = findCheck(run, title);
  return check && check.outcome !== 'NOT_VERIFIED' ? check.actual : null;
}

const TRANSFERS = 'Transfers in the ledger';

/** The number of postings of one type in the ledger. */
export function countPostings(run: Run, type: 'TRANSFER' | 'REVERSAL'): number | null {
  const posted = run.evidence.ledgerTransactions.filter((transaction) => transaction.type === type).length;
  // While a run continues, its steps already name postings that the list does not contain yet.
  const known = Math.max(posted, countSteps(run, type));
  return known > 0 || actualOf(run, TRANSFERS) !== null ? known : null;
}

/** What all transfers have moved together. Reversals are not subtracted. */
export function amountTransferred(run: Run): string | null {
  return amountOf(run, 'TRANSFER');
}

export const amountReversed = (run: Run): string | null => amountOf(run, 'REVERSAL');

function amountOf(run: Run, type: string): string | null {
  const postings = run.evidence.ledgerTransactions.filter((transaction) => transaction.type === type);
  return postings.length > 0 || actualOf(run, TRANSFERS) !== null
    ? sumMoney(postings.map(({ amount }) => amount))
    : null;
}

export type BalanceEffect = {
  first: Evidence['balances'][number];
  last: Evidence['balances'][number];
  /** What each account has gained. It is negative for a debit. */
  source: string;
  destination: string;
  totalBefore: string;
  totalAfter: string;
};

/** The effect on both accounts, or null if the balances were only recorded once. */
export function balanceEffect({ evidence: { balances } }: Run): BalanceEffect | null {
  const [first] = balances;
  const last = balances.at(-1);
  if (!first || !last || first === last) {
    return null;
  }
  return {
    first,
    last,
    source: fromCents(toCents(last.source) - toCents(first.source)),
    destination: fromCents(toCents(last.destination) - toCents(first.destination)),
    totalBefore: sumMoney([first.source, first.destination]),
    totalAfter: sumMoney([last.source, last.destination]),
  };
}

/** What both accounts hold together, or null if the ledger has not reported the same total every time. */
export function totalOfBalances({ evidence: { balances } }: Run): string | null {
  const totals = balances.map(({ source, destination }) => sumMoney([source, destination]));
  const [first] = totals;
  return first !== undefined && totals.length > 1 && totals.every((total) => total === first) ? first : null;
}

export type CheckCount = { passed: number; failed: number; unknown: number; total: number };

export function countChecks({ evidence: { expectations } }: Run): CheckCount {
  const count = (outcome: Expectation['outcome']) =>
    expectations.filter((expectation) => expectation.outcome === outcome).length;
  return {
    passed: count('CONFIRMED'),
    failed: count('CONTRADICTED'),
    unknown: count('NOT_VERIFIED'),
    total: expectations.length,
  };
}

/** "8 of 8 checks passed", or null before anything was compared. */
export function describeChecks(run: Run): string | null {
  const { passed, total } = countChecks(run);
  return total === 0 ? null : `${passed} of ${total} checks passed`;
}

/** Payments and ledger transactions that an integrity check has read, in all workspaces together. */
export function countExamined({ evidence: { notes } }: Run): { payments: number; postings: number } | null {
  const found = notes.flatMap((note) => {
    const match = /(\d+) payments? and (\d+) ledger transactions? were examined/.exec(note);
    return match ? [{ payments: Number(match[1]), postings: Number(match[2]) }] : [];
  });
  return found.length === 0
    ? null
    : {
        payments: found.reduce((sum, { payments }) => sum + payments, 0),
        postings: found.reduce((sum, { postings }) => sum + postings, 0),
      };
}

export const moneyOrNull = (amount: string | null) => (amount === null ? null : formatMoney(amount));

export const ended = (run: Run) => isFinished(run.status);
