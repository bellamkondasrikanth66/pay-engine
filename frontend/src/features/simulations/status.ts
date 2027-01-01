import type { Tone } from '@/components/shared/StatusBadge';
import { readable } from '@/lib/text';

import type { Category, ExecutionType } from './api';

type Description = { label: string; tone: Tone; text: string };

const STATUSES: Record<string, Description> = {
  CREATED: { label: 'Starting', tone: 'info', text: 'The simulation is waiting for its turn.' },
  PREPARING: { label: 'Preparing', tone: 'info', text: 'The accounts for this simulation are being opened.' },
  RUNNING: { label: 'Running', tone: 'info', text: 'The scenario is being carried out.' },
  VERIFYING: {
    label: 'Verifying',
    tone: 'info',
    text: 'The records of the services are being compared with the expected results.',
  },
  PENDING_RECOVERY: {
    label: 'Pending recovery',
    tone: 'warning',
    text: 'The result is not known yet. PayEngine recovers on its own, and this page sends nothing again.',
  },
  PASSED: {
    label: 'Passed',
    tone: 'success',
    text: 'All verification checks passed.',
  },
  FAILED: {
    label: 'Failed',
    tone: 'error',
    text: 'At least one verification check failed.',
  },
  INCONCLUSIVE: {
    label: 'Inconclusive',
    tone: 'warning',
    text: 'The result could not be fully verified, so this run counts neither as passed nor as failed.',
  },
};

export const describeRunStatus = (status: string): Description =>
  // A status that this version does not know must not look like a success.
  STATUSES[status] ?? { label: readable(status), tone: 'neutral', text: 'This status is not known here.' };

const FINAL = ['PASSED', 'FAILED', 'INCONCLUSIVE'];

export const isFinished = (status: string) => FINAL.includes(status);

export const EXECUTION_TYPES: Record<ExecutionType, { label: string; text: string }> = {
  LIVE: {
    label: 'Live transaction',
    text: 'The real services process real requests in your sandbox.',
  },
  CONTROLLED_FAILURE: {
    label: 'Controlled failure',
    text: 'The real services process a real request in your sandbox. One failure is simulated, for this payment only.',
  },
  RECORDED: {
    label: 'Recorded demonstration',
    text: 'You see an earlier test run. Nothing happens in your sandbox.',
  },
};

/** In the order of the filter. */
export const CATEGORIES: { value: Category; label: string }[] = [
  { value: 'PAYMENT_RELIABILITY', label: 'Payment Reliability' },
  { value: 'CONCURRENCY', label: 'Concurrency' },
  { value: 'FRAUD_DETECTION', label: 'Fraud Detection' },
  { value: 'FAILURE_RECOVERY', label: 'Failure Recovery' },
  { value: 'FINANCIAL_INTEGRITY', label: 'Financial Integrity' },
];

/** "0.8 s", "12 s" or "2 min 5 s" */
export function formatDuration(milliseconds: number): string {
  if (milliseconds < 9_950) {
    return `${(milliseconds / 1000).toFixed(1)} s`;
  }
  const seconds = Math.round(milliseconds / 1000);
  return seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
}

/** "+446 ms" or "+3.85 s" since the start. The clock of another service can be a little behind. */
export function formatElapsed(start: string, moment: string): string {
  const milliseconds = Date.parse(moment) - Date.parse(start);
  const size = Math.abs(milliseconds);
  const sign = milliseconds < 0 ? '−' : '+';
  return size < 1000 ? `${sign}${size} ms` : `${sign}${(size / 1000).toFixed(2)} s`;
}
