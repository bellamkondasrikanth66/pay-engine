import type { Run } from '../api';

export type Step = Run['steps'][number];

/** The steps that a service can report. The pages know them by their titles, which are part of the evidence. */
const TITLES = {
  'Accounts opened': 'ACCOUNTS_OPENED',
  'Virtual balance deposited': 'FUNDED',
  'Balances recorded: before': 'BALANCES_BEFORE',
  'Balances recorded: after the payment': 'BALANCES_BETWEEN',
  'Balances recorded: after': 'BALANCES_AFTER',
  'Balances recorded: after the refund': 'BALANCES_AFTER',
  'Payment request sent': 'REQUESTED',
  'Duplicate requests recognized': 'DUPLICATES_RECOGNIZED',
  'Payment stored': 'STORED',
  'Checks started': 'CHECKS_STARTED',
  'Checks passed, transfer requested': 'CHECKS_PASSED',
  'Fraud alert recorded': 'ALERT',
  'Ledger committed the transfer': 'TRANSFER',
  'Ledger committed the reversal': 'REVERSAL',
  'Payment completed': 'COMPLETED',
  'Payment rejected': 'REJECTED',
  'Payment held for review': 'HELD',
  'Retry scheduled': 'RETRY_SCHEDULED',
  'Payment tried again': 'RETRIED',
  'Outcome unknown, payment waits for proof': 'OUTCOME_UNKNOWN',
  'Refund requested': 'REFUND_REQUESTED',
  'Refund started': 'REFUND_STARTED',
  'Payment refunded': 'REFUNDED',
  'The same refund requested again': 'REFUND_REPEATED',
  'Another refund requested': 'REFUND_REFUSED',
  'Event stored in the outbox': 'EVENT_STORED',
  'Notifications checked': 'NOTIFICATIONS_CHECKED',
  'Event published': 'EVENT_PUBLISHED',
  'Notifications created': 'NOTIFIED',
  'Scope fixed': 'SCOPE_FIXED',
  'Ledger recalculated': 'LEDGER_EXAMINED',
  'Payments compared': 'PAYMENTS_COMPARED',
} as const;

export type StepKind = (typeof TITLES)[keyof typeof TITLES] | 'OTHER';

const isKnown = (title: string): title is keyof typeof TITLES => Object.hasOwn(TITLES, title);

/** "Payment completed: PAY-…" is of the same kind as "Payment completed". */
export function kindOf({ title }: Pick<Step, 'title'>): StepKind {
  if (isKnown(title)) {
    return TITLES[title];
  }
  const [general = ''] = title.split(': ');
  if (isKnown(general)) {
    return TITLES[general];
  }
  return /^\d+ payment requests sent together$/.test(title) ? 'REQUESTED' : 'OTHER';
}

export const findStep = (run: Run, kind: StepKind): Step | undefined =>
  run.steps.find((step) => kindOf(step) === kind);

export const countSteps = (run: Run, kind: StepKind): number =>
  run.steps.filter((step) => kindOf(step) === kind).length;

/** Milliseconds between two recorded moments, or null if one of them was not recorded. */
export function timeBetween(run: Run, first: StepKind, second: StepKind): number | null {
  const [from, to] = [findStep(run, first), findStep(run, second)];
  return from && to ? Date.parse(to.occurredAt) - Date.parse(from.occurredAt) : null;
}
