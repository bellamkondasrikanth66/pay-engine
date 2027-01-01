import type { Tone } from '@/components/shared/StatusBadge';
import { describePaymentStatus } from '@/features/payments/status';
import { formatMoney, fromCents, toCents } from '@/lib/money';

import type { Run } from '../api';
import { describeRunStatus, formatDuration } from '../status';
import {
  actualOf,
  amountReversed,
  amountTransferred,
  balanceEffect,
  countChecks,
  countExamined,
  countPostings,
  moneyOrNull,
} from './findings';
import { countSteps, findStep, timeBetween } from './steps';
import { capitalize, describeCheck, describeValue, inWords, quantity } from './wording';

/** One number of a result. Null means that it is not known, which the page never shows as zero. */
export type Metric = { label: string; value: string | null; tone?: Tone; note?: string };

/** What matters about a run of one scenario. */
type Result = {
  metrics: (run: Run) => Metric[];
  /** For a run that has passed. Null if a part of the sentence has no evidence. */
  sentence: (run: Run) => string | null;
};

const text = (value: number | null) => (value === null ? null : String(value));

const duration = (milliseconds: number | null) =>
  milliseconds === null ? null : formatDuration(milliseconds);

const total = (run: Run): Metric => ({ label: 'Duration', value: duration(run.durationMs) });

const transfers = (run: Run): Metric => ({
  label: 'Ledger transfers',
  value: text(countPostings(run, 'TRANSFER')),
});

const transferred = (run: Run): Metric => ({
  label: 'Amount transferred',
  value: moneyOrNull(amountTransferred(run)),
});

const amount = (run: Run) => moneyOrNull(run.evidence.payments[0]?.amount ?? null);

/** How many payments have a status, or null as long as none is known. */
function countPayments({ evidence: { payments } }: Run, status: string): number | null {
  return payments.length === 0 ? null : payments.filter((payment) => payment.status === status).length;
}

function paymentStatus({ evidence: { payments } }: Run, label: string): Metric {
  const [payment] = payments;
  if (!payment) {
    return { label, value: null };
  }
  const { label: value, tone } = describePaymentStatus(payment.status);
  return { label, value, tone };
}

/** What the paying account had at the beginning. */
const available = ({ evidence: { balances } }: Run) => balances[0]?.source ?? null;

function shortfall(run: Run): string | null {
  const [funds, requested] = [available(run), run.evidence.payments[0]?.amount];
  return funds && requested && toCents(requested) > toCents(funds)
    ? fromCents(toCents(requested) - toCents(funds))
    : null;
}

const delivered = (run: Run): number | null => {
  const count = actualOf(run, 'Notifications in total');
  return count === null ? null : Number(count);
};

const OWED = 'Your workspace: money owed to customers equals the funding';

const RESULTS: Record<string, Result> = {
  'duplicate-payment': {
    metrics: (run) => {
      const { requests } = run.evidence;
      const known = requests.length > 0;
      return [
        { label: 'Requests sent', value: known ? String(requests.length) : null },
        {
          label: 'Duplicates recognized',
          value: known ? String(requests.filter(({ duplicate }) => duplicate).length) : null,
        },
        transfers(run),
        transferred(run),
        total(run),
      ];
    },
    sentence: (run) => {
      const { requests, payments } = run.evidence;
      const moved = amountTransferred(run);
      return requests.length > 0 && payments.length > 0 && moved
        ? `${capitalize(quantity(requests.length, 'request'))} resulted in ${quantity(payments.length, 'payment')}. Only ${formatMoney(moved)} was transferred.`
        : null;
    },
  },

  'concurrent-payments': {
    metrics: (run) => {
      const { requests } = run.evidence;
      return [
        { label: 'Requests submitted', value: requests.length > 0 ? String(requests.length) : null },
        { label: 'Successful payments', value: text(countPayments(run, 'COMPLETED')), tone: 'success' },
        { label: 'Rejected payments', value: text(countPayments(run, 'REJECTED')), tone: 'error' },
        { label: 'Remaining balance', value: moneyOrNull(balanceEffect(run)?.last.source ?? null) },
        total(run),
      ];
    },
    sentence: (run) => {
      const [completed, rejected] = [countPayments(run, 'COMPLETED'), countPayments(run, 'REJECTED')];
      const effect = balanceEffect(run);
      return completed !== null && rejected !== null && effect
        ? `${capitalize(inWords(completed))} of ${inWords(run.evidence.payments.length)} payments succeeded and ${inWords(rejected)} were rejected. The paying account keeps ${formatMoney(effect.last.source)}.`
        : null;
    },
  },

  'insufficient-balance': {
    metrics: (run) => [
      { label: 'Available balance', value: moneyOrNull(available(run)) },
      { label: 'Requested amount', value: amount(run) },
      { label: 'Shortfall', value: moneyOrNull(shortfall(run)), tone: 'error' },
      transferred(run),
      total(run),
    ],
    sentence: (run) => {
      const [requested, funds, moved] = [amount(run), moneyOrNull(available(run)), amountTransferred(run)];
      return requested && funds && moved === '0.00'
        ? `The payment of ${requested} was rejected because only ${funds} was available. No money was transferred.`
        : null;
    },
  },

  'high-value-payment': {
    metrics: (run) => [
      { label: 'Requested amount', value: amount(run) },
      paymentStatus(run, 'Payment status'),
      transfers(run),
      transferred(run),
      total(run),
    ],
    sentence: (run) => {
      const requested = amount(run);
      return requested && amountTransferred(run) === '0.00'
        ? `The payment of ${requested} is held for review. No money was transferred.`
        : null;
    },
  },

  'fraudulent-payment': {
    metrics: (run) => [
      { label: 'Requested amount', value: amount(run) },
      paymentStatus(run, 'Decision'),
      transfers(run),
      transferred(run),
      total(run),
    ],
    sentence: (run) => {
      const requested = amount(run);
      return requested && amountTransferred(run) === '0.00'
        ? `The fraud rules declined the payment of ${requested}. No money was transferred.`
        : null;
    },
  },

  'lost-response': {
    metrics: (run) => [
      { label: 'Payment amount', value: amount(run) },
      paymentStatus(run, 'Recovery status'),
      transfers(run),
      { label: 'Recovery duration', value: duration(timeBetween(run, 'OUTCOME_UNKNOWN', 'COMPLETED')) },
      total(run),
    ],
    sentence: (run) => {
      const moved = amountTransferred(run);
      return moved && countPostings(run, 'TRANSFER') === 1
        ? `The ledger’s response was lost, but recovery found the existing transfer. ${formatMoney(moved)} was transferred exactly once.`
        : null;
    },
  },

  'service-outage': {
    metrics: (run) => [
      { label: 'Payment amount', value: amount(run) },
      {
        label: 'Recovery attempts',
        value: findStep(run, 'RETRY_SCHEDULED') ? String(countSteps(run, 'RETRIED')) : null,
      },
      paymentStatus(run, 'Payment status'),
      transfers(run),
      total(run),
    ],
    sentence: (run) => {
      const [moved, retries] = [amountTransferred(run), countSteps(run, 'RETRIED')];
      return moved && retries > 0 && countPostings(run, 'TRANSFER') === 1
        ? `The ledger was unavailable at first. The payment completed after ${inWords(retries)} ${retries > 1 ? 'retries' : 'retry'}, and ${formatMoney(moved)} was transferred exactly once.`
        : null;
    },
  },

  'delayed-notification': {
    metrics: (run) => [
      paymentStatus(run, 'Payment status'),
      { label: 'Payment duration', value: duration(timeBetween(run, 'REQUESTED', 'COMPLETED')) },
      { label: 'Notification delay', value: duration(timeBetween(run, 'COMPLETED', 'NOTIFIED')) },
      { label: 'Notifications delivered', value: text(delivered(run)) },
      total(run),
    ],
    sentence: (run) => {
      const [count, delay] = [delivered(run), timeBetween(run, 'COMPLETED', 'NOTIFIED')];
      return count && delay !== null
        ? `The payment completed without waiting. ${capitalize(quantity(count, 'notification'))} followed ${formatDuration(delay)} later.`
        : null;
    },
  },

  'payment-refund': {
    metrics: (run) => {
      const [transferCount, reversalCount] = [countPostings(run, 'TRANSFER'), countPostings(run, 'REVERSAL')];
      const effect = balanceEffect(run);
      return [
        { label: 'Original payment', value: moneyOrNull(amountTransferred(run)) },
        { label: 'Refund amount', value: moneyOrNull(amountReversed(run)), tone: 'info' },
        {
          label: 'Ledger postings',
          value:
            transferCount === null || reversalCount === null ? null : String(transferCount + reversalCount),
        },
        // Between the payment and the refund, the effect is not final.
        {
          label: 'Net financial effect',
          value: effect && run.durationMs !== null ? formatMoney(effect.source) : null,
        },
        total(run),
      ];
    },
    sentence: (run) => {
      const [moved, returned, effect] = [amountTransferred(run), amountReversed(run), balanceEffect(run)];
      return moved && moved === returned && effect?.source === '0.00' && effect.destination === '0.00'
        ? `${formatMoney(moved)} was transferred and then refunded in full. Both accounts have their original balances again.`
        : null;
    },
  },

  'financial-integrity': {
    metrics: (run) => {
      const checks = countChecks(run);
      const examined = countExamined(run);
      const owed = run.evidence.expectations.find(({ title }) => title === OWED);
      return [
        { label: 'Customer balances', value: actualOf(run, OWED), note: 'Your workspace' },
        { label: 'Funding provided', value: owed?.expected ?? null, note: 'Your workspace' },
        { label: 'Transactions examined', value: text(examined?.postings ?? null) },
        {
          label: 'Discrepancies',
          value: checks.total === 0 ? null : String(checks.failed),
          tone: checks.failed > 0 ? 'error' : undefined,
        },
        { label: 'Checks passed', value: checks.total === 0 ? null : `${checks.passed} of ${checks.total}` },
      ];
    },
    sentence: (run) => {
      const examined = countExamined(run);
      return examined
        ? `No discrepancies in ${examined.payments} payments and ${examined.postings} ledger transactions of your workspace and your simulations.`
        : null;
    },
  },
};

/** A scenario that this version of the page does not know still has a duration and its checks. */
export function readMetrics(run: Run): Metric[] {
  const result = RESULTS[run.scenarioId];
  if (result) {
    return result.metrics(run);
  }
  const { passed, total: all } = countChecks(run);
  return [total(run), { label: 'Checks passed', value: all === 0 ? null : `${passed} of ${all}` }];
}

/** What has happened, in one or two sentences. */
export function summarize(run: Run): string {
  const general = describeRunStatus(run.status).text;
  if (run.status === 'PASSED') {
    return RESULTS[run.scenarioId]?.sentence(run) ?? general;
  }
  if (run.status === 'FAILED') {
    const { failed, total: all } = countChecks(run);
    const first = run.evidence.expectations.find(({ outcome }) => outcome === 'CONTRADICTED');
    return first
      ? `${failed} of ${all} checks failed. ${describeCheck(first.title)}: expected ${describeValue(first.expected)}, found ${describeValue(first.actual)}.`
      : general;
  }
  if (run.status === 'PENDING_RECOVERY' && run.waitingFor) {
    return `${general} Waiting for ${run.waitingFor}.`;
  }
  return run.problem?.message ?? general;
}
