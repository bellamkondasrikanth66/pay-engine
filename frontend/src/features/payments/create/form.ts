import type { Account } from '@/features/accounts/api';
import type { WalletState } from '@/features/accounts/queries';
import { formatMoney, parseAmountInput, toCents } from '@/lib/money';
import * as z from '@/lib/zod';

import type { PaymentRequest } from '../api';

export const MAX_TEXT = 255;

const account = (message: string) =>
  z.custom<Account | null>().transform((value, context) => {
    if (!value) {
      context.addIssue({ code: 'custom', message });
      return z.NEVER;
    }
    return value;
  });

export const paymentFormSchema = z
  .object({
    source: account('Choose the account that pays.'),
    destination: account('Choose the account that receives the money.'),
    amount: z.string().transform((text, context) => {
      const { amount, error } = parseAmountInput(text);
      if (error !== undefined) {
        context.addIssue({ code: 'custom', message: error });
        return z.NEVER;
      }
      return amount;
    }),
    description: z
      .string()
      .trim()
      .max(MAX_TEXT, `Use at most ${MAX_TEXT} characters.`)
      .regex(/^\P{Cc}*$/u, 'Use only ordinary characters.'),
  })
  .refine(({ source, destination }) => source.id !== destination.id, {
    path: ['destination'],
    message: 'Choose two different accounts.',
  });

export type PaymentFormInput = {
  source: Account | null;
  destination: Account | null;
  amount: string;
  description: string;
};

export type PaymentDraft = z.output<typeof paymentFormSchema>;

type Rejection = { field: 'source' | 'destination' | 'amount'; message: string };

/**
 * Compares a payment with what the services last said about its accounts. This only saves the user a
 * detour: the payment service checks everything again, because a balance can change at any moment.
 */
export function checkAccounts(
  { source, destination, amount }: PaymentDraft,
  walletOf: (accountId: string) => WalletState,
): Rejection[] {
  const rejections: Rejection[] = [];
  for (const [field, { id, status }] of [
    ['source', source],
    ['destination', destination],
  ] as const) {
    if (status !== 'ACTIVE') {
      rejections.push({ field, message: 'This account is frozen and cannot be used for payments.' });
    } else if (walletOf(id).kind === 'opening') {
      rejections.push({
        field,
        message: 'The wallet of this account is being opened. Try again in a moment.',
      });
    } else if (walletOf(id).kind === 'missing') {
      rejections.push({ field, message: 'This account has no wallet and cannot be used for payments.' });
    }
  }
  const wallet = walletOf(source.id);
  if (wallet.kind === 'available' && toCents(amount) > toCents(wallet.balance.balance)) {
    const available = formatMoney(wallet.balance.balance);
    rejections.push({ field: 'amount', message: `This is more than the available ${available}.` });
  }
  return rejections;
}

export const EMPTY_FORM: PaymentFormInput = { source: null, destination: null, amount: '', description: '' };

export function toRequest({ source, destination, amount, description }: PaymentDraft): PaymentRequest {
  return {
    sourceAccountId: source.id,
    destinationAccountId: destination.id,
    amount,
    currency: 'USD',
    ...(description && { description }),
  };
}
