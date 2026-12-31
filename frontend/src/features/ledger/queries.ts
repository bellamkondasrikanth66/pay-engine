import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { getEntries, getTransaction } from './api';

export const ledgerKeys = { all: ['ledger'] as const };

export const entriesQuery = (accountId: string, page: number, size: number) =>
  queryOptions({
    queryKey: [...ledgerKeys.all, 'entries', accountId, { page, size }],
    queryFn: ({ signal }) => getEntries(accountId, { page, size }, signal),
    // Keep the rows while the page changes, and never show the entries of another account.
    placeholderData: (previous, query) =>
      query?.queryKey[2] === accountId ? keepPreviousData(previous) : undefined,
  });

/** A posted transaction never changes. */
export const transactionQuery = (id: string) =>
  queryOptions({
    queryKey: ['ledger-transaction', id],
    queryFn: ({ signal }) => getTransaction(id, signal),
    staleTime: Infinity,
  });
