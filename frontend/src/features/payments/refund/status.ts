import type { Tone } from '@/components/shared/StatusBadge';
import { readable } from '@/lib/text';

const DESCRIPTIONS: Record<string, { label: string; tone: Tone; explanation: string }> = {
  INITIATED: { label: 'Initiated', tone: 'neutral', explanation: 'The refund will be processed.' },
  PROCESSING: { label: 'Processing', tone: 'neutral', explanation: 'The money is being returned.' },
  RETRY_SCHEDULED: {
    label: 'Retry scheduled',
    tone: 'neutral',
    explanation: 'A service was unavailable. The refund will be tried again.',
  },
  PENDING_CONFIRMATION: {
    label: 'Confirming',
    tone: 'warning',
    explanation: 'The money may have been returned already. The outcome is being checked.',
  },
  COMPLETED: { label: 'Completed', tone: 'success', explanation: 'The full amount was returned.' },
  REJECTED: { label: 'Declined', tone: 'error', explanation: 'The refund was refused. No money was moved.' },
  FAILED: {
    label: 'Failed',
    tone: 'error',
    explanation: 'The refund could not be processed. No money was moved.',
  },
  MANUAL_REVIEW: {
    label: 'Manual review',
    tone: 'warning',
    explanation: 'The outcome could not be confirmed automatically. A person has to look at it.',
  },
};

export const describeRefundStatus = (status: string) =>
  DESCRIPTIONS[status] ?? { label: readable(status), tone: 'neutral' as const, explanation: '' };
