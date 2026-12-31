import type { Account, Customer } from '@/features/accounts/api';
import type { HistoryEntry, Payment, Refund } from '@/features/payments/api';
import { addDays, startOfDay } from '@/lib/dates';
import { fromCents, toCents } from '@/lib/money';

/** All tests happen at this moment. */
export const NOW = new Date('2026-12-30T21:30:00Z');

/** Looks like a random UUID and is always the same for the same number. */
export const uuid = (kind: number, number: number) =>
  `${String(kind).padStart(8, '0')}-0000-4000-8000-${String(number).padStart(12, '0')}`;

export type FakeAccount = Account & { cents: bigint | null };

type Person = { name: string; dollars: number | null; status?: string; type?: string };

const PEOPLE: Person[] = [
  { name: 'Alex Morgan', dollars: 25_000 },
  { name: 'Olivia Bennett', dollars: 15_000 },
  { name: 'Ethan Parker', dollars: 12_500, type: 'SAVINGS' },
  { name: 'Sophia Carter', dollars: 8_000 },
  { name: 'Noah Mitchell', dollars: 20_000 },
  { name: 'Liam Turner', dollars: 640, status: 'FROZEN' },
  { name: 'Grace Kim', dollars: null, type: 'SAVINGS' },
  ...Array.from({ length: 23 }, (_, index) => ({ name: `Test Customer ${index + 1}`, dollars: 100 + index })),
];

export function createAccounts(): { accounts: FakeAccount[]; customers: Customer[] } {
  const accounts = PEOPLE.map(({ name, dollars, status = 'ACTIVE', type = 'CHECKING' }, index) => {
    const createdAt = addDays(NOW, -70 - index).toISOString();
    return {
      id: uuid(1, index + 1),
      accountNumber: `PE${String(48_213_977_100 + index * 7).padStart(12, '0')}`,
      customerId: uuid(2, index + 1),
      customerName: name,
      accountType: type,
      currency: 'USD',
      status,
      createdAt,
      updatedAt: createdAt,
      cents: dollars === null ? null : BigInt(dollars) * 100n,
    };
  });
  const customers = accounts.map(({ customerId, customerName, createdAt }) => {
    const [firstName = '', ...rest] = customerName.split(' ');
    const lastName = rest.join(' ');
    const email = `${customerName.toLowerCase().replaceAll(' ', '.')}@example.com`;
    return { id: customerId, firstName, lastName, email, createdAt };
  });
  return { accounts, customers };
}

/** Net volume of each day, for the 30 days before December 1 and the 30 days from it. */
const DAILY_DOLLARS = [
  3500, 1800, 2000, 2800, 1900, 2600, 4700, 5000, 2500, 1900, 2100, 800, 700, 3450, 3900, 5000, 5100, 5200,
  3600, 800, 1050, 3350, 3500, 2600, 5700, 6350, 4600, 1200, 4050, 3800, 2400, 4100, 6650, 5550, 4250, 4350,
  3700, 2650, 1500, 3900, 6200, 5250, 5350, 7950, 3900, 1850, 1950, 4200, 3150, 4100, 6450, 6450, 4650, 3200,
  4850, 3000, 3050, 5950, 8150, 5550,
];

/** The day and the amount of payments that did not simply succeed. */
const OTHERS: [status: string, days: number[], dollars: number][] = [
  ['FRAUD_REVIEW', [4, 9, 16, 22, 27, 35, 36, 45, 48, 49, 52, 56, 58, 59], 5400],
  ['MANUAL_REVIEW', [33, 54], 320],
  ['REJECTED', [8, 17, 32, 39, 47, 55, 57], 12_500],
  ['FAILED', [44], 75],
  ['REFUNDED', [2, 11, 19, 25, 30, 31, 34, 41, 46, 50, 53], 655.5],
];

const DESCRIPTIONS = ['Rent', 'Invoice 1042', 'Dinner', null, 'Concert tickets', 'Shared groceries'];

const reference = (number: number) =>
  `PAY-${(number * 7_919_317_771 + 36 ** 11).toString(36).toUpperCase().slice(0, 12).padEnd(12, '0')}`;

export function createPayments(): Payment[] {
  const firstDay = addDays(startOfDay(NOW), 1 - DAILY_DOLLARS.length);
  const payments: Payment[] = [];

  function add(day: number, minutes: number, cents: bigint, status: string) {
    const number = payments.length + 1;
    const createdAt = new Date(addDays(firstDay, day).getTime() + minutes * 60_000);
    const from = number % 5;
    const to = (from + 1 + (number % 4)) % 5;
    payments.push({
      id: uuid(3, number),
      paymentReference: reference(number),
      sourceAccountId: uuid(1, from + 1),
      destinationAccountId: uuid(1, to + 1),
      amount: fromCents(cents),
      currency: 'USD',
      description: DESCRIPTIONS[number % DESCRIPTIONS.length] ?? null,
      status,
      ...failureOf(status),
      createdAt: createdAt.toISOString(),
      updatedAt: new Date(createdAt.getTime() + 2000).toISOString(),
      completedAt: ['COMPLETED', 'REFUNDED'].includes(status)
        ? new Date(createdAt.getTime() + 2000).toISOString()
        : null,
    });
  }

  DAILY_DOLLARS.forEach((dollars, day) => {
    const count = 4 + ((day * 5) % 5);
    let left = BigInt(dollars) * 100n;
    for (let index = 0; index < count; index += 1) {
      const share = index === count - 1 ? left : (left * BigInt(35 + ((day + index) % 4) * 8)) / 100n;
      left -= share;
      add(day, 480 + index * 45, share, 'COMPLETED');
    }
  });
  for (const [status, days, dollars] of OTHERS) {
    days.forEach((day, index) =>
      add(day, 870 + index, toCents(String(dollars)) + BigInt(index * 2500), status),
    );
  }
  return payments.sort((first, second) => second.createdAt.localeCompare(first.createdAt));
}

function failureOf(status: string): Pick<Payment, 'failureCode' | 'failureReason'> {
  switch (status) {
    case 'REJECTED':
      return { failureCode: 'PAYMENT_DECLINED', failureReason: 'The payment was declined.' };
    case 'FAILED':
      return { failureCode: 'LEDGER_UNAVAILABLE', failureReason: 'The ledger could not be reached.' };
    default:
      return { failureCode: null, failureReason: null };
  }
}

const WAY: Record<string, string[]> = {
  COMPLETED: ['COMPLETED'],
  REFUNDED: ['COMPLETED', 'REFUND_PENDING', 'REFUNDED'],
  REFUND_PENDING: ['COMPLETED', 'REFUND_PENDING'],
  MANUAL_REVIEW: ['PENDING_CONFIRMATION', 'MANUAL_REVIEW'],
};

const TEXTS: Record<string, string> = {
  INITIATED: 'The payment was accepted',
  PROCESSING: 'The transfer is being submitted to the ledger',
  COMPLETED: 'The ledger confirmed the transfer',
  FRAUD_REVIEW: 'The payment is held for review',
  REJECTED: 'The payment was declined',
  REFUND_PENDING: 'A refund was requested',
  REFUNDED: 'The ledger confirmed the reversal',
};

export function createHistory(payment: Payment): HistoryEntry[] {
  const steps = ['INITIATED', 'VALIDATING', 'PROCESSING', ...(WAY[payment.status] ?? [payment.status])];
  const known = [...new Set(steps.slice(0, steps.indexOf(payment.status) + 1))];
  return known.map((newStatus, index) => ({
    previousStatus: known[index - 1] ?? null,
    newStatus,
    reasonCode: null,
    description: TEXTS[newStatus] ?? null,
    correlationId: uuid(9, 1),
    occurredAt: new Date(new Date(payment.createdAt).getTime() + index * 400).toISOString(),
  }));
}

export function createRefunds(payments: Payment[]): Refund[] {
  return payments
    .filter(({ status }) => status === 'REFUNDED')
    .map((payment, index) => ({
      id: uuid(4, index + 1),
      refundReference: payment.paymentReference.replace('PAY-', 'REF-'),
      paymentId: payment.id,
      amount: payment.amount,
      currency: 'USD',
      reason: 'Customer requested refund',
      status: 'COMPLETED',
      failureCode: null,
      failureReason: null,
      createdAt: payment.updatedAt,
      updatedAt: payment.updatedAt,
      completedAt: payment.updatedAt,
    }));
}
