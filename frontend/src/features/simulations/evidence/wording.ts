import type { Evidence } from '../api';
import type { Step } from './steps';

/*
 * The services describe their evidence in their own words. These are the words of the pages. Only the
 * text is different: numbers, amounts, codes and outcomes stay exactly as they were recorded.
 */
const CHECKS: Record<string, string> = {
  'Requests recognized as duplicates': 'Duplicates recognized',
  'Payment named by all answers': 'Unique payment references',
  'Payments stored': 'Payments created',
  'Payments completed': 'Successful payments',
  'Status of the payment': 'Payment status',
  'Transfers in the ledger': 'Ledger transfers',
  'Reversals in the ledger': 'Ledger reversals',
  'Taken from the paying account': 'Amount debited',
  'Added to the receiving account': 'Amount credited',
  'Balance of the paying account': 'Paying account balance',
  'Balance of the receiving account': 'Receiving account balance',
  'Negative balances found by the ledger': 'Negative balances',
  'Funds for the payment': 'Available funds',
  'Severity of the fraud alert': 'Fraud alert severity',
  'Payment after the failure': 'Payment status after the failure',
  'Transfer and lost answer': 'Order of transfer and lost response',
  'Status after the recovery': 'Payment status after recovery',
  'Notifications when the payment was complete': 'Notifications at payment completion',
  'Time until the event was published': 'Delay until publication',
  'Moved by the payment': 'Amount transferred',
  'The reversal refers to': 'Reversed transaction',
  'The repeated request returned': 'Repeated refund request returned',
  'Answer to another refund': 'Response to a second refund',
};

export const describeCheck = (title: string): string => CHECKS[title] ?? title;

/** "Your workspace: negative balances" is the check "Negative balances" of your workspace. */
export function splitScope(title: string): { scope: string; name: string } {
  const [, scope, name] = /^(Your [^:]+): (.+)$/.exec(title) ?? [];
  return scope && name ? { scope, name: capitalize(name) } : { scope: '', name: title };
}

export function describeValue(value: string): string {
  const payments = /^(\d+) payment\(s\)$/.exec(value);
  if (payments?.[1]) {
    return payments[1];
  }
  return value === 'The same one' ? '1' : value;
}

const STEPS: Record<string, string> = {
  'Accounts opened': 'Simulation accounts prepared',
  'Virtual balance deposited': 'Virtual funds deposited',
  'Checks started': 'Payment checks started',
  'Outcome unknown, payment waits for proof': 'Outcome unknown, awaiting confirmation',
  'Payment tried again': 'Payment retried',
  'The same refund requested again': 'Same refund requested again',
  'Another refund requested': 'Second refund requested',
  'Scope fixed': 'Scope determined',
};

export function describeStep({ title, detail }: Pick<Step, 'title' | 'detail'>): {
  title: string;
  detail: string;
} {
  const sent = /^(\d+) payment requests sent together$/.exec(title);
  const duplicates = /^(\d+) of \d+ requests got the payment that existed already$/.exec(detail);
  return {
    title: sent?.[1]
      ? `${capitalize(inWords(Number(sent[1])))} payment requests submitted`
      : (STEPS[title] ?? title),
    detail: duplicates?.[1]
      ? `${capitalize(inWords(Number(duplicates[1])))} duplicate requests returned the existing payment.`
      : detail,
  };
}

const MOMENTS: Record<string, string> = {
  Before: 'Before payment',
  'After the payment': 'After payment',
  'After the refund': 'After refund',
};

/** Two moments need no explanation. With a refund, there are three. */
export const describeMoment = (moment: string, moments: number): string =>
  moments > 2 ? (MOMENTS[moment] ?? moment) : moment;

export type Check = Evidence['expectations'][number];

const WORDS = ['no', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten'];

/** "five", or "12" from eleven on. */
export const inWords = (count: number): string => WORDS[count] ?? String(count);

export const capitalize = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/** "one payment", "five payments", "two retries" or "no payment" */
export const quantity = (count: number, noun: string): string =>
  `${inWords(count)} ${count > 1 ? `${noun}s`.replace(/rys$/, 'ries') : noun}`;
