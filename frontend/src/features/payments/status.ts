import type { Tone } from '@/components/shared/StatusBadge';
import { readable } from '@/lib/text';

export const PAYMENT_STATUSES = [
  'INITIATED',
  'VALIDATING',
  'PROCESSING',
  'RETRY_SCHEDULED',
  'PENDING_CONFIRMATION',
  'COMPLETED',
  'REJECTED',
  'FAILED',
  'FRAUD_REVIEW',
  'MANUAL_REVIEW',
  'REFUND_PENDING',
  'REFUNDED',
] as const;

export type PaymentStatus = (typeof PAYMENT_STATUSES)[number];

type Description = { label: string; tone: Tone; explanation: string };

const DESCRIPTIONS: Record<PaymentStatus, Description> = {
  INITIATED: {
    label: 'Initiated',
    tone: 'neutral',
    explanation: 'The payment is stored and will be processed.',
  },
  VALIDATING: { label: 'Validating', tone: 'neutral', explanation: 'The accounts are being checked.' },
  PROCESSING: { label: 'Processing', tone: 'neutral', explanation: 'The transfer is being made.' },
  RETRY_SCHEDULED: {
    label: 'Retry scheduled',
    tone: 'neutral',
    explanation: 'A service was unavailable. No money has moved yet, and the payment will be tried again.',
  },
  PENDING_CONFIRMATION: {
    label: 'Confirming',
    tone: 'warning',
    explanation: 'The money may have moved. The outcome is being checked, so do not pay again.',
  },
  COMPLETED: { label: 'Completed', tone: 'success', explanation: 'The money has been transferred.' },
  REJECTED: { label: 'Declined', tone: 'error', explanation: 'The payment was refused. No money was moved.' },
  FAILED: {
    label: 'Failed',
    tone: 'error',
    explanation: 'The payment could not be processed. No money was moved.',
  },
  FRAUD_REVIEW: {
    label: 'In review',
    tone: 'warning',
    explanation: 'The payment is held for review. No money was moved.',
  },
  MANUAL_REVIEW: {
    label: 'Manual review',
    tone: 'warning',
    explanation: 'The outcome could not be confirmed automatically. A person has to look at it.',
  },
  REFUND_PENDING: {
    label: 'Refund pending',
    tone: 'info',
    explanation: 'The money has been transferred, and a refund is in progress.',
  },
  REFUNDED: { label: 'Refunded', tone: 'info', explanation: 'The full amount was returned to the payer.' },
};

/** A status that this version does not know yet is shown by its own name instead of hidden. */
export function describePaymentStatus(status: string): Description {
  return (
    DESCRIPTIONS[status as PaymentStatus] ?? { label: readable(status), tone: 'neutral', explanation: '' }
  );
}

/** The five groups of the overview. Together, they contain every status exactly once. */
export const STATUS_GROUPS = [
  {
    key: 'completed',
    label: 'Completed',
    statuses: ['COMPLETED', 'REFUND_PENDING'],
    colour: 'var(--status-completed)',
  },
  {
    key: 'review',
    label: 'In review',
    statuses: ['FRAUD_REVIEW', 'MANUAL_REVIEW'],
    colour: 'var(--status-review)',
  },
  { key: 'declined', label: 'Declined', statuses: ['REJECTED', 'FAILED'], colour: 'var(--status-declined)' },
  { key: 'refunded', label: 'Refunded', statuses: ['REFUNDED'], colour: 'var(--status-refunded)' },
  {
    key: 'progress',
    label: 'In progress',
    statuses: ['INITIATED', 'VALIDATING', 'PROCESSING', 'RETRY_SCHEDULED', 'PENDING_CONFIRMATION'],
    colour: 'var(--status-other)',
  },
] as const satisfies { key: string; label: string; statuses: PaymentStatus[]; colour: string }[];

export type StatusGroup = (typeof STATUS_GROUPS)[number];

const IN_PROGRESS = new Set<string>([
  'INITIATED',
  'VALIDATING',
  'PROCESSING',
  'RETRY_SCHEDULED',
  'PENDING_CONFIRMATION',
  'REFUND_PENDING',
]);

/** Whether the status will change without a person doing something. */
export const isInProgress = (status: string) => IN_PROGRESS.has(status);

export const isHeld = (status: string) => status === 'FRAUD_REVIEW' || status === 'MANUAL_REVIEW';

export const canBeRefunded = (status: string) => status === 'COMPLETED';
