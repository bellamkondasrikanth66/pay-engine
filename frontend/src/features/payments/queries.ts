import { keepPreviousData, type QueryClient, queryOptions } from '@tanstack/react-query';

import { accountKeys } from '@/features/accounts/queries';
import { ledgerKeys } from '@/features/ledger/queries';
import { notificationKeys } from '@/features/notifications/queries';

import {
  getPayment,
  getPaymentHistory,
  getRefunds,
  type Payment,
  type PaymentFilters,
  searchPayments,
} from './api';
import { pollPayment } from './polling';

export const paymentKeys = {
  all: ['payments'] as const,
  lists: ['payments', 'list'] as const,
  statistics: ['payments', 'statistics'] as const,
  detail: (id: string) => ['payments', 'detail', id] as const,
};

export const paymentListQuery = (filters: PaymentFilters) =>
  queryOptions({
    queryKey: [...paymentKeys.lists, filters],
    queryFn: ({ signal }) => searchPayments(filters, signal),
    placeholderData: keepPreviousData,
  });

/** Follows a payment until it is finished, held or has taken too long. */
export const paymentQuery = (id: string) =>
  queryOptions({
    queryKey: paymentKeys.detail(id),
    queryFn: ({ signal }) => getPayment(id, signal),
    refetchInterval: pollPayment,
  });

/** The status is part of the key, so a change of the payment loads its history again. */
export const paymentHistoryQuery = (id: string, status: string) =>
  queryOptions({
    queryKey: [...paymentKeys.detail(id), 'history', status],
    queryFn: ({ signal }) => getPaymentHistory(id, signal),
    placeholderData: keepPreviousData,
  });

export const refundsQuery = (id: string, status: string) =>
  queryOptions({
    queryKey: [...paymentKeys.detail(id), 'refunds', status],
    queryFn: ({ signal }) => getRefunds(id, signal),
    placeholderData: keepPreviousData,
  });

/** After a payment has changed, everything that depends on it is asked for again when it is shown. */
export function refreshAfterPayment(queryClient: QueryClient, payment?: Payment) {
  if (payment) {
    queryClient.setQueryData(paymentKeys.detail(payment.id), payment);
  }
  for (const queryKey of [
    paymentKeys.lists,
    paymentKeys.statistics,
    accountKeys.balances,
    ledgerKeys.all,
    notificationKeys.all,
  ]) {
    void queryClient.invalidateQueries({ queryKey });
  }
}
