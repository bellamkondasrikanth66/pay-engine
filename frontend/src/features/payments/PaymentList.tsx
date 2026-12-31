import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';

import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Pagination } from '@/components/shared/Pagination';

import type { PaymentFilters } from './api';
import { PaymentTable } from './PaymentTable';
import { paymentListQuery } from './queries';
import type { TextSearch } from './usePaymentSearch';

type PaymentListProps = {
  caption: string;
  search: TextSearch;
  filters: PaymentFilters;
  onPageChange: (page: number) => void;
  /** What to say if there are no payments at all, or none with these filters. */
  empty: ReactNode;
  withSource?: boolean;
  /** Keeps new payments coming in while the page is open. */
  refresh?: boolean;
};

const REFRESH_MS = 30_000;

/** One page of payments with every state that it can be in. */
export function PaymentList({ search, filters, onPageChange, empty, refresh, ...table }: PaymentListProps) {
  const { data, error, isPlaceholderData, isFetching, refetch } = useQuery({
    ...paymentListQuery({
      ...filters,
      ...(search.kind === 'filter' && { reference: search.reference, accountId: search.accountId }),
    }),
    enabled: search.kind === 'filter',
    refetchInterval: refresh ? REFRESH_MS : false,
  });

  if (search.kind === 'no-match') {
    return (
      <EmptyState title="No payments found" className="border-t">
        {search.reason}
      </EmptyState>
    );
  }
  if (search.kind === 'error') {
    return (
      <ErrorState
        title="The search could not be completed"
        error={search.error}
        onRetry={search.retry}
        className="border-t"
      />
    );
  }
  if (search.kind === 'loading' || (!data && !error)) {
    return <LoadingRows rows={filters.size} />;
  }
  if (!data) {
    return (
      <ErrorState
        title="Payments could not be loaded"
        error={error}
        onRetry={() => void refetch()}
        retrying={isFetching}
        className="border-t"
      />
    );
  }
  if (data.content.length === 0) {
    return <div className="border-t">{empty}</div>;
  }
  return (
    <>
      <PaymentTable payments={data.content} stale={isPlaceholderData} {...table} />
      <Pagination {...data} label="payments" onPageChange={onPageChange} />
    </>
  );
}
