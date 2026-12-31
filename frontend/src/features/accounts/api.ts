import { get, post } from '@/api/client';
import { id, instant, money, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

const accountSchema = z.object({
  id,
  accountNumber: z.string(),
  customerId: id,
  customerName: z.string(),
  accountType: z.string(),
  currency: z.string(),
  status: z.string(),
  createdAt: instant,
  updatedAt: instant,
});

export type Account = z.infer<typeof accountSchema>;

const customerSchema = z.object({
  id,
  firstName: z.string(),
  lastName: z.string(),
  email: z.string(),
  createdAt: instant,
});

export type Customer = z.infer<typeof customerSchema>;

const balanceSchema = z.object({ accountId: id, balance: money, currency: z.string(), updatedAt: instant });

export type Balance = z.infer<typeof balanceSchema>;

export const ACCOUNT_TYPES = ['CHECKING', 'SAVINGS'] as const;

export type AccountType = (typeof ACCOUNT_TYPES)[number];

export type AccountFilters = {
  id?: readonly string[];
  search?: string;
  status?: string;
  accountType?: string;
  customerId?: string;
  page: number;
  size: number;
};

export const searchAccounts = (filters: AccountFilters, signal?: AbortSignal) =>
  get(pageOf(accountSchema), '/api/v1/accounts', { query: filters, signal });

export const getAccount = (accountId: string, signal?: AbortSignal) =>
  get(accountSchema, `/api/v1/accounts/${accountId}`, { signal });

export const getCustomer = (customerId: string, signal?: AbortSignal) =>
  get(customerSchema, `/api/v1/customers/${customerId}`, { signal });

/** Accounts without a wallet are missing in the answer. */
export const getBalances = (accountIds: readonly string[], signal?: AbortSignal) =>
  get(z.array(balanceSchema), '/api/v1/ledger/balances', { query: { accountId: accountIds }, signal });

export const createCustomer = (request: { firstName: string; lastName: string; email: string }) =>
  post(customerSchema, '/api/v1/customers', { body: request });

export const createAccount = (request: { customerId: string; accountType: AccountType; currency: 'USD' }) =>
  post(accountSchema, '/api/v1/accounts', { body: request });
