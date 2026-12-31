import { useQuery } from '@tanstack/react-query';
import { ChevronRightIcon } from 'lucide-react';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { Card, CardHeader } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { PageHeader } from '@/components/shared/PageHeader';
import { Pagination } from '@/components/shared/Pagination';
import { type Column, DataTable } from '@/components/tables/DataTable';
import { AccountSelect } from '@/features/accounts/AccountSelect';
import { AccountStatusBadge } from '@/features/accounts/AccountStatusBadge';
import type { Account } from '@/features/accounts/api';
import { accountQuery, useWallets } from '@/features/accounts/queries';
import { WalletBalance } from '@/features/accounts/WalletBalance';
import { formatExactTime } from '@/lib/dates';
import { readPage } from '@/lib/pages';
import { readable } from '@/lib/text';

import type { LedgerEntry } from './api';
import { increasesWallet } from './entries';
import { entriesQuery } from './queries';
import { TransactionDrawer } from './TransactionDrawer';

const PAGE_SIZE = 20;

export function LedgerPage() {
  const [params, setParams] = useSearchParams();
  const accountId = params.get('account') ?? '';
  const { data: account, error } = useQuery({ ...accountQuery(accountId), enabled: accountId !== '' });

  return (
    <>
      <PageHeader
        title="Ledger"
        description="The entries of an account in the double-entry ledger. They are never changed or deleted."
      />
      <Card aria-label="Account" className="mb-4.5 grid gap-5 p-4 sm:p-6 md:grid-cols-2 md:items-end">
        <div className="space-y-1.5">
          <p className="font-medium" id="ledger-account">
            Account
          </p>
          <AccountSelect
            label="Account"
            value={account ?? null}
            onChange={({ id }) => setParams({ account: id })}
          />
        </div>
        {account && <CurrentBalance account={account} />}
      </Card>
      {accountId === '' ? (
        <Card>
          <EmptyState title="Choose an account">Its ledger entries appear here.</EmptyState>
        </Card>
      ) : error ? (
        <Card>
          <ErrorState title="The account could not be loaded" error={error} />
        </Card>
      ) : (
        <Entries
          key={accountId}
          accountId={accountId}
          page={readPage(params)}
          onPageChange={(page) =>
            setParams({ account: accountId, ...(page > 0 && { page: String(page + 1) }) })
          }
        />
      )}
    </>
  );
}

function CurrentBalance({ account }: { account: Account }) {
  const { wallet } = useWallets([account.id]);
  const state = wallet(account.id);
  return (
    <div className="flex items-end justify-between gap-4 md:justify-end md:gap-8">
      <div className="md:text-right">
        <p className="text-sm text-muted-foreground">Current balance</p>
        <p className="text-2xl">
          <WalletBalance wallet={state} className="font-bold tracking-[-0.03em]" />
          {state.kind === 'available' && (
            <span className="ml-1.5 text-base text-muted-foreground">{state.balance.currency}</span>
          )}
        </p>
      </div>
      <AccountStatusBadge status={account.status} wallet={state} />
    </div>
  );
}

type EntriesProps = { accountId: string; page: number; onPageChange: (page: number) => void };

function Entries({ accountId, page, onPageChange }: EntriesProps) {
  const [shown, setShown] = useState<string | null>(null);
  const { data, error, isPlaceholderData, isFetching, refetch } = useQuery(
    entriesQuery(accountId, page, PAGE_SIZE),
  );

  function renderEntries() {
    if (!data) {
      if (!error) {
        return <LoadingRows rows={8} />;
      }
      return error instanceof ApiError && error.isNotFound ? (
        <EmptyState title="No wallet" className="border-t">
          The ledger does not know this account yet, so it has no entries.{' '}
          <Link to={`/accounts/${accountId}`} className="font-medium text-foreground underline">
            View account
          </Link>
        </EmptyState>
      ) : (
        <ErrorState
          title="Entries could not be loaded"
          error={error}
          onRetry={() => void refetch()}
          retrying={isFetching}
          className="border-t"
        />
      );
    }
    if (data.content.length === 0) {
      return (
        <EmptyState title="No entries yet" className="border-t">
          The wallet exists, and nothing was posted to it.
        </EmptyState>
      );
    }
    return (
      <>
        <DataTable
          caption="Ledger entries, newest first"
          columns={createColumns(setShown)}
          rows={data.content}
          rowKey={({ id }) => id}
          stale={isPlaceholderData}
          renderCard={(entry) => <EntryCard entry={entry} onShow={setShown} />}
        />
        <Pagination {...data} label="entries" onPageChange={onPageChange} />
      </>
    );
  }

  return (
    <Card aria-labelledby="entries-title" className="overflow-hidden">
      <CardHeader
        title="Entries"
        id="entries-title"
        description="For a customer account, a credit increases the balance and a debit decreases it."
      />
      {renderEntries()}
      <TransactionDrawer transactionId={shown} accountId={accountId} onClose={() => setShown(null)} />
    </Card>
  );
}

function EntryCard({ entry, onShow }: { entry: LedgerEntry; onShow: (transactionId: string) => void }) {
  return (
    <div className="flex items-start justify-between gap-4">
      <div className="min-w-0 space-y-0.5 text-sm text-muted-foreground">
        <ShowButton entry={entry} onShow={onShow} className="text-base font-medium text-foreground" />
        {entry.description && <p className="wrap-anywhere">{entry.description}</p>}
        <p>{formatExactTime(entry.createdAt)}</p>
      </div>
      <div className="shrink-0 text-right">
        <MoneyDisplay amount={entry.amount} className="font-semibold" />
        <p className="text-sm text-muted-foreground">{readable(entry.entryType)}</p>
      </div>
    </div>
  );
}

function ShowButton(props: { entry: LedgerEntry; onShow: (id: string) => void; className?: string }) {
  const { entry, onShow, className } = props;
  return (
    <button
      type="button"
      onClick={() => onShow(entry.transactionId)}
      className={`${className ?? ''} text-left outline-none after:absolute after:inset-0 focus-visible:after:ring-2 focus-visible:after:ring-ring focus-visible:after:ring-inset`}
    >
      {readable(entry.transactionType)}
      <span className="sr-only">, show transaction</span>
    </button>
  );
}

function createColumns(onShow: (transactionId: string) => void): Column<LedgerEntry>[] {
  const amount = (entryType: LedgerEntry['entryType']): Column<LedgerEntry> => ({
    id: entryType,
    header: readable(entryType),
    cell: ({ row }) =>
      row.original.entryType === entryType ? (
        <MoneyDisplay
          amount={row.original.amount}
          className={increasesWallet(entryType) ? 'font-semibold text-success-text' : 'font-semibold'}
        />
      ) : (
        <span className="sr-only">None</span>
      ),
    meta: { align: 'right' },
  });

  return [
    {
      id: 'posted',
      header: 'Posted',
      cell: ({ row }) => <span className="whitespace-nowrap">{formatExactTime(row.original.createdAt)}</span>,
    },
    {
      id: 'type',
      header: 'Type',
      cell: ({ row }) => <ShowButton entry={row.original} onShow={onShow} className="font-medium" />,
    },
    {
      id: 'description',
      header: 'Description',
      cell: ({ row }) => <span className="wrap-anywhere">{row.original.description}</span>,
    },
    {
      id: 'reference',
      header: 'Reference',
      cell: ({ row }) => (
        <span className="text-sm whitespace-nowrap text-muted-foreground">
          {row.original.referenceId.slice(0, 8)}
        </span>
      ),
      meta: { className: 'max-lg:hidden' },
    },
    amount('DEBIT'),
    amount('CREDIT'),
    {
      id: 'open',
      header: () => <span className="sr-only">Details</span>,
      cell: () => <ChevronRightIcon className="ml-auto size-4 text-muted-foreground" aria-hidden="true" />,
      meta: { className: 'w-14' },
    },
  ];
}
