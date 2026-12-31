import { keepPreviousData, queryOptions, useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';

import {
  type Account,
  type AccountFilters,
  type Balance,
  getAccount,
  getBalances,
  getCustomer,
  searchAccounts,
} from './api';

export const accountKeys = {
  all: ['accounts'] as const,
  lists: ['accounts', 'list'] as const,
  detail: (id: string) => ['accounts', 'detail', id] as const,
  /** Not below "all": balances change with every payment, and accounts do not. */
  balances: ['balances'] as const,
};

/** The services accept this many IDs in one request. */
export const MAX_IDS = 50;

/** Names and account numbers never change, so tables can keep them for a while. */
const NAMES_STALE_MS = 5 * 60_000;

export const accountListQuery = (filters: AccountFilters) =>
  queryOptions({
    queryKey: [...accountKeys.lists, filters],
    queryFn: ({ signal }) => searchAccounts(filters, signal),
    placeholderData: keepPreviousData,
  });

export const accountQuery = (id: string) =>
  queryOptions({ queryKey: accountKeys.detail(id), queryFn: ({ signal }) => getAccount(id, signal) });

export const customerQuery = (id: string) =>
  queryOptions({
    queryKey: ['customers', id],
    queryFn: ({ signal }) => getCustomer(id, signal),
    staleTime: NAMES_STALE_MS,
  });

/** Sorted and without duplicates, so that the same accounts always have the same key. */
function normalize(ids: readonly string[]): string[] {
  return [...new Set(ids)].sort().slice(0, MAX_IDS);
}

/**
 * The accounts of a whole table with one request. An ID that is not in the map is either still
 * loading or unknown.
 */
export function useAccountsById(ids: readonly string[]): Map<string, Account> {
  const wanted = normalize(ids);
  const { data } = useQuery({
    queryKey: [...accountKeys.all, 'names', wanted],
    queryFn: ({ signal }) => searchAccounts({ id: wanted, page: 0, size: MAX_IDS }, signal),
    enabled: wanted.length > 0,
    staleTime: NAMES_STALE_MS,
    placeholderData: keepPreviousData,
  });
  return useMemo(() => new Map(data?.content.map((account) => [account.id, account])), [data]);
}

export type WalletState =
  | { kind: 'available'; balance: Balance }
  /** The account is new, and the services are opening its wallet. */
  | { kind: 'opening' }
  /** The ledger has answered, and this account is not known to it. */
  | { kind: 'missing' }
  | { kind: 'loading' }
  /** The ledger has not answered. This says nothing about the wallet. */
  | { kind: 'unavailable' };

/** Usually, a wallet follows within a second. After this time, nobody should be told to wait for it. */
const OPENING_MS = 10 * 60_000;

const OPENING_INTERVAL_MS = 2_000;

type WalletOwner = Pick<Account, 'id' | 'createdAt'>;

/** @param at when the ledger said that it does not know the account */
const isOpening = ({ createdAt }: WalletOwner, at: number) => at - Date.parse(createdAt) < OPENING_MS;

/** The balances of a whole table with one request. It is repeated while a new account has no wallet. */
export function useWallets(accounts: readonly WalletOwner[]) {
  const wanted = normalize(accounts.map(({ id }) => id));
  const { data, isError, refetch, isFetching, dataUpdatedAt } = useQuery({
    queryKey: [...accountKeys.balances, wanted],
    queryFn: ({ signal }) => getBalances(wanted, signal),
    enabled: wanted.length > 0,
    refetchInterval: ({ state }) => {
      const found = new Set(state.data?.map(({ accountId }) => accountId));
      const waiting = accounts.some((account) => !found.has(account.id) && isOpening(account, Date.now()));
      return state.data && waiting ? OPENING_INTERVAL_MS : false;
    },
  });
  const balances = useMemo(() => new Map(data?.map((balance) => [balance.accountId, balance])), [data]);

  function wallet(accountId: string): WalletState {
    const balance = balances.get(accountId);
    if (balance) {
      return { kind: 'available', balance };
    }
    if (data) {
      const account = accounts.find(({ id }) => id === accountId);
      return { kind: account && isOpening(account, dataUpdatedAt) ? 'opening' : 'missing' };
    }
    return { kind: isError ? 'unavailable' : 'loading' };
  }

  return { wallet, isError, isFetching, refetch };
}

/** Whether an account could take part in a payment. An unknown state is left to the payment service. */
export const hasNoWallet = ({ kind }: WalletState) => kind === 'missing' || kind === 'opening';
