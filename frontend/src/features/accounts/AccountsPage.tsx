import { useQuery } from '@tanstack/react-query';
import { ChevronRightIcon, PlusIcon } from 'lucide-react';
import { useState } from 'react';
import { useLocation, useSearchParams } from 'react-router';

import { Card } from '@/components/shared/Card';
import { CopyButton } from '@/components/shared/CopyButton';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { Pagination } from '@/components/shared/Pagination';
import { SearchInput } from '@/components/shared/SearchInput';
import { type Column, DataTable } from '@/components/tables/DataTable';
import { RowLink } from '@/components/tables/RowLink';
import { Button } from '@/components/ui/button';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatDay } from '@/lib/dates';
import { readPage } from '@/lib/pages';
import { readable } from '@/lib/text';

import { AccountStatusBadge } from './AccountStatusBadge';
import { type Account, ACCOUNT_TYPES } from './api';
import { NewAccountDialog } from './create/NewAccountDialog';
import { accountListQuery, useWallets, type WalletState } from './queries';
import { describeAccount } from './text';
import { WalletBalance } from './WalletBalance';

const PAGE_SIZE = 20;

const ALL = 'all';

const STATUSES = ['ACTIVE', 'FROZEN'];

export function AccountsPage() {
  const [params, setParams] = useSearchParams();
  const [creating, setCreating] = useState(false);
  const search = (params.get('q') ?? '').slice(0, 100);
  const status = STATUSES.find((known) => known === params.get('status'));
  const accountType = ACCOUNT_TYPES.find((known) => known === params.get('type'));
  const filtered = Boolean(search || status || accountType);
  const { data, error, isPlaceholderData, isFetching, refetch } = useQuery(
    accountListQuery({ search, status, accountType, page: readPage(params), size: PAGE_SIZE }),
  );

  /** Every change except of the page goes back to the first page. */
  function change(changes: Record<string, string>, options?: { replace?: boolean }) {
    const next = { q: search, status: status ?? '', type: accountType ?? '', ...changes };
    setParams(new URLSearchParams(Object.entries(next).filter(([, value]) => value !== '')), options);
  }

  function filter(name: string, label: string, value: string | undefined, values: readonly string[]) {
    return (
      <Select value={value ?? ALL} onValueChange={(next) => change({ [name]: next === ALL ? '' : next })}>
        <SelectTrigger aria-label={label}>
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          <SelectItem value={ALL}>{`All ${label.toLowerCase()}`}</SelectItem>
          {values.map((option) => (
            <SelectItem key={option} value={option}>
              {readable(option)}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    );
  }

  return (
    <>
      <PageHeader title="Accounts" description="Customers and the balances of their wallets.">
        <Button onClick={() => setCreating(true)} className="max-sm:flex-1">
          <PlusIcon aria-hidden="true" /> New account
        </Button>
      </PageHeader>
      <Card aria-label="Accounts" className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-3 px-4 py-4 sm:px-6">
          <SearchInput
            value={search}
            onChange={(text) => change({ q: text }, { replace: true })}
            placeholder="Search by name or number"
            label="Search accounts by customer name or account number"
            className="w-full sm:w-80"
          />
          {filter('status', 'Statuses', status, STATUSES)}
          {filter('type', 'Types', accountType, ACCOUNT_TYPES)}
          {filtered && (
            <Button variant="ghost" onClick={() => setParams({})}>
              Clear filters
            </Button>
          )}
        </div>
        {data ? (
          data.content.length > 0 ? (
            <>
              <AccountTable accounts={data.content} stale={isPlaceholderData} />
              <Pagination
                {...data}
                label="accounts"
                onPageChange={(page) => change({ page: page > 0 ? String(page + 1) : '' })}
              />
            </>
          ) : (
            <EmptyState title={filtered ? 'No accounts found' : 'No accounts yet'} className="border-t">
              {filtered
                ? 'No account matches the search and all of these filters.'
                : 'Create an account for a customer to see it here.'}
            </EmptyState>
          )
        ) : error ? (
          <ErrorState
            title="Accounts could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
            className="border-t"
          />
        ) : (
          <LoadingRows rows={PAGE_SIZE} />
        )}
      </Card>
      <NewAccountDialog open={creating} onOpenChange={setCreating} />
    </>
  );
}

function AccountTable({ accounts, stale }: { accounts: Account[]; stale: boolean }) {
  const location = useLocation();
  const back = `${location.pathname}${location.search}`;
  const { wallet, isError, refetch } = useWallets(accounts.map(({ id }) => id));
  const columns = createColumns(wallet, back);

  return (
    <>
      {isError && (
        <Notice kind="warning" title="Balances are not available right now" className="mx-4 mb-4 sm:mx-6">
          <Button variant="link" size="link" className="text-sm" onClick={() => void refetch()}>
            Load balances again
          </Button>
        </Notice>
      )}
      <DataTable
        caption="Accounts"
        columns={columns}
        rows={accounts}
        rowKey={({ id }) => id}
        stale={stale}
        renderCard={(account) => (
          <div className="flex items-start justify-between gap-4">
            <div className="min-w-0 space-y-0.5">
              <RowLink to={`/accounts/${account.id}`} state={{ back }} className="font-medium wrap-anywhere">
                {account.customerName}
              </RowLink>
              <p className="text-sm text-muted-foreground">{describeAccount(account)}</p>
            </div>
            <div className="flex shrink-0 flex-col items-end gap-2">
              <WalletBalance wallet={wallet(account.id)} className="font-semibold" />
              <AccountStatusBadge status={account.status} wallet={wallet(account.id)} />
            </div>
          </div>
        )}
      />
    </>
  );
}

function createColumns(wallet: (id: string) => WalletState, back: string): Column<Account>[] {
  return [
    {
      id: 'customer',
      header: 'Customer',
      cell: ({ row }) => (
        <RowLink to={`/accounts/${row.original.id}`} state={{ back }} className="font-medium wrap-anywhere">
          {row.original.customerName}
        </RowLink>
      ),
    },
    {
      id: 'number',
      header: 'Account number',
      cell: ({ row }) => (
        <span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
          {row.original.accountNumber}
          <CopyButton value={row.original.accountNumber} label="account number" />
        </span>
      ),
    },
    { id: 'type', header: 'Type', cell: ({ row }) => readable(row.original.accountType) },
    {
      id: 'status',
      header: 'Status',
      cell: ({ row }) => <AccountStatusBadge status={row.original.status} wallet={wallet(row.original.id)} />,
    },
    {
      id: 'opened',
      header: 'Opened',
      cell: ({ row }) => <span className="whitespace-nowrap">{formatDay(row.original.createdAt)}</span>,
      meta: { className: 'max-lg:hidden' },
    },
    {
      id: 'balance',
      header: 'Balance',
      cell: ({ row }) => (
        <span className="whitespace-nowrap">
          <WalletBalance wallet={wallet(row.original.id)} className="font-semibold" />
          {wallet(row.original.id).kind === 'available' && (
            <span className="ml-1.5 text-sm text-muted-foreground">{row.original.currency}</span>
          )}
        </span>
      ),
      meta: { align: 'right' },
    },
    {
      id: 'open',
      header: () => <span className="sr-only">Details</span>,
      cell: () => <ChevronRightIcon className="ml-auto size-4 text-muted-foreground" aria-hidden="true" />,
      meta: { className: 'w-14' },
    },
  ];
}
