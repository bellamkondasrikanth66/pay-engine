import { readable } from '@/lib/text';

const RULES: Record<string, string> = {
  HIGH_TRANSACTION_AMOUNT: 'High amount',
  HARD_TRANSACTION_LIMIT: 'Above the transaction limit',
  EXCESSIVE_PAYMENT_VELOCITY: 'Many payments in a short time',
  HIGH_ROLLING_VOLUME: 'High total in a short time',
  MULTIPLE_BENEFICIARIES: 'Many different recipients',
  REPEATED_PAYMENT_FAILURES: 'Repeated failed payments',
};

export const RULE_CODES = Object.keys(RULES);

export const describeRule = (code: string) => RULES[code] ?? readable(code);

export const DECISIONS = [
  { key: 'ALLOW', label: 'Allowed', colour: 'var(--status-completed)' },
  { key: 'REVIEW', label: 'Held for review', colour: 'var(--status-review)' },
  { key: 'BLOCK', label: 'Blocked', colour: 'var(--status-declined)' },
] as const;
