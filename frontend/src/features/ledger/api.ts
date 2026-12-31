import { get } from '@/api/client';
import { id, instant, money, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

const entrySchema = z.object({
  id,
  transactionId: id,
  referenceId: id,
  transactionType: z.string(),
  entryType: z.enum(['DEBIT', 'CREDIT']),
  amount: money,
  currency: z.string(),
  description: z.string().nullable(),
  createdAt: instant,
});

export type LedgerEntry = z.infer<typeof entrySchema>;

const transactionSchema = z.object({
  id,
  referenceId: id,
  type: z.string(),
  amount: money,
  currency: z.string(),
  description: z.string().nullable(),
  reversalOf: id.nullable(),
  createdAt: instant,
  entries: z.array(
    z.object({
      accountId: id.nullable(),
      accountCode: z.string().nullable(),
      entryType: z.enum(['DEBIT', 'CREDIT']),
      amount: money,
    }),
  ),
});

export type LedgerTransaction = z.infer<typeof transactionSchema>;

export const getEntries = (accountId: string, page: { page: number; size: number }, signal?: AbortSignal) =>
  get(pageOf(entrySchema), `/api/v1/ledger/accounts/${accountId}/entries`, { query: page, signal });

export const getTransaction = (transactionId: string, signal?: AbortSignal) =>
  get(transactionSchema, `/api/v1/ledger/transactions/${transactionId}`, { signal });
