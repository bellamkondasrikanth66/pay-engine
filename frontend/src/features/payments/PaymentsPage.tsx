import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useSearchParams } from 'react-router';

import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { PageHeader } from '@/components/shared/PageHeader';
import { SearchInput } from '@/components/shared/SearchInput';
import { Button } from '@/components/ui/button';
import { accountQuery } from '@/features/accounts/queries';

import { NewPaymentButton } from './create/NewPaymentButton';
import { FilterMenu } from './FilterMenu';
import { countFilters, type PaymentListFilters, readFilters, toQuery, writeFilters } from './filters';
import { PaymentList } from './PaymentList';
import { usePaymentSearch } from './usePaymentSearch';

const PAGE_SIZE = 20;

/** All filters are in the address, so a filtered list survives a reload and can be shared. */
export function PaymentsPage() {
  const [params, setParams] = useSearchParams();
  const filters = useMemo(() => readFilters(params), [params]);
  const search = usePaymentSearch(filters.search, filters.account);
  const { data: account } = useQuery({ ...accountQuery(filters.account), enabled: filters.account !== '' });
  const active = countFilters(filters);

  /** Other filters have other pages, so each change goes back to the first one. */
  const change = (changes: Partial<PaymentListFilters>, options?: { replace?: boolean }) =>
    setParams(writeFilters({ ...filters, page: 0, ...changes }), options);

  return (
    <>
      <PageHeader title="Payments" description="Every transfer between accounts, and what became of it.">
        <NewPaymentButton className="max-sm:flex-1" />
      </PageHeader>
      <Card aria-label="Payments" className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-3 px-4 py-4 sm:px-6">
          <SearchInput
            value={filters.search}
            // Typing must not fill the history of the browser with half words.
            onChange={(text) => change({ search: text }, { replace: true })}
            placeholder="Search payments"
            label="Search payments by customer name, account number or payment reference"
            className="min-w-0 flex-1 sm:max-w-80"
          />
          <FilterMenu filters={filters} account={account ?? null} onChange={change} />
          {active > 0 && (
            <Button variant="ghost" onClick={() => setParams({})}>
              Clear filters
            </Button>
          )}
        </div>
        <PaymentList
          caption="Payments"
          search={search}
          filters={{ ...toQuery(filters), page: filters.page, size: PAGE_SIZE }}
          onPageChange={(page) => change({ page })}
          withSource
          refresh
          empty={
            active > 0 ? (
              <EmptyState
                title="No payments found"
                action={
                  <Button variant="outline" size="sm" onClick={() => setParams({})}>
                    Clear filters
                  </Button>
                }
              >
                No payment matches all of these filters.
              </EmptyState>
            ) : (
              <EmptyState title="No payments yet">Create a payment to see it here.</EmptyState>
            )
          }
        />
      </Card>
    </>
  );
}
