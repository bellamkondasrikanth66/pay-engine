import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { BackLink } from '@/components/shared/BackLink';
import { Card, CardHeader } from '@/components/shared/Card';
import { CopyButton } from '@/components/shared/CopyButton';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { Button } from '@/components/ui/button';
import { NewPaymentButton } from '@/features/payments/create/NewPaymentButton';
import { PaymentList } from '@/features/payments/PaymentList';
import { formatExactTime } from '@/lib/dates';
import { readable } from '@/lib/text';

import { AccountStatusBadge } from './AccountStatusBadge';
import type { Account } from './api';
import { accountQuery, customerQuery, useWallets } from './queries';
import { WalletBalance } from './WalletBalance';

const PAGE_SIZE = 10;

export function AccountDetailsPage() {
  const { id = '' } = useParams();
  const { data: account, error, refetch, isFetching } = useQuery(accountQuery(id));

  if (account) {
    return <AccountDetails key={account.id} account={account} />;
  }
  if (!error) {
    return <LoadingPage />;
  }
  const missing = error instanceof ApiError && (error.isNotFound || error.status === 400);
  return (
    <>
      <BackLink to="/accounts">Accounts</BackLink>
      <PageHeader title="Account" />
      <Card>
        {missing ? (
          <EmptyState title="Account not found">There is no account with this ID.</EmptyState>
        ) : (
          <ErrorState
            title="The account could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        )}
      </Card>
    </>
  );
}

function AccountDetails({ account }: { account: Account }) {
  const { id, status, customerId } = account;
  const [page, setPage] = useState(0);
  const customer = useQuery(customerQuery(customerId));
  const { wallet: walletOf, refetch } = useWallets([account]);
  const wallet = walletOf(id);

  return (
    <>
      <BackLink to="/accounts">Accounts</BackLink>
      <PageHeader
        title={account.customerName}
        description={
          <span className="mt-1.5 flex flex-wrap items-center gap-x-3 gap-y-2">
            <AccountStatusBadge status={status} wallet={wallet} />
            <span className="inline-flex items-center gap-1">
              {account.accountNumber}
              <CopyButton value={account.accountNumber} label="account number" />
            </span>
          </span>
        }
      >
        {status === 'ACTIVE' && wallet.kind === 'available' && (
          <NewPaymentButton source={account} className="max-sm:flex-1" />
        )}
      </PageHeader>

      {status === 'FROZEN' && (
        <Notice kind="warning" title="This account is frozen" className="mb-5">
          <p>It cannot send or receive payments.</p>
        </Notice>
      )}
      {wallet.kind === 'opening' && (
        <Notice kind="info" title="The wallet is being opened" className="mb-5">
          <p>
            This happens automatically and usually takes a second. If the ledger is not available, it is tried
            again until it works.
          </p>
        </Notice>
      )}
      {wallet.kind === 'missing' && (
        <Notice kind="warning" title="This account has no wallet" className="mb-5">
          <p>
            The ledger does not know this account, so it has no balance and cannot send or receive payments.
          </p>
        </Notice>
      )}

      <div className="mb-4.5 grid gap-4.5 lg:grid-cols-2">
        <Card aria-labelledby="balance-title">
          <CardHeader title="Available balance" id="balance-title" />
          <div className="border-t px-4 py-5 sm:px-6">
            <p className="text-3xl leading-10">
              <WalletBalance wallet={wallet} className="font-bold tracking-[-0.03em]" />
              {wallet.kind === 'available' && (
                <span className="ml-2 text-base text-muted-foreground">{wallet.balance.currency}</span>
              )}
            </p>
            {wallet.kind === 'available' && (
              <p className="mt-1 text-sm text-muted-foreground">
                Last changed on {formatExactTime(wallet.balance.updatedAt)}
              </p>
            )}
            {wallet.kind === 'unavailable' && (
              <Button variant="outline" size="sm" className="mt-3" onClick={() => void refetch()}>
                Try again
              </Button>
            )}
            {wallet.kind === 'available' && (
              <Button variant="outline" size="sm" className="mt-4" asChild>
                <Link to={`/ledger?account=${id}`}>View ledger entries</Link>
              </Button>
            )}
          </div>
        </Card>
        <Card aria-labelledby="account-title">
          <CardHeader title="Account" id="account-title" />
          <DetailList className="border-t px-4 sm:px-6">
            <Detail label="Type">{readable(account.accountType)}</Detail>
            <Detail label="Currency">{account.currency}</Detail>
            <Detail label="Email">{customer.data?.email ?? (customer.isError ? 'Not available' : '')}</Detail>
            <Detail label="Opened">{formatExactTime(account.createdAt)}</Detail>
            <Detail label="Account ID">
              <span className="text-sm text-muted-foreground">{id.slice(0, 8)}…</span>
              <CopyButton value={id} label="account ID" />
            </Detail>
          </DetailList>
        </Card>
      </div>

      <Card aria-labelledby="activity-title" className="overflow-hidden">
        <CardHeader title="Recent payments" id="activity-title">
          <Button variant="outline" size="sm" asChild>
            <Link to={`/payments?account=${id}`}>View all</Link>
          </Button>
        </CardHeader>
        <PaymentList
          caption={`Payments of ${account.customerName}`}
          search={{ kind: 'filter', accountId: [id] }}
          filters={{ page, size: PAGE_SIZE }}
          onPageChange={setPage}
          withSource
          empty={
            <EmptyState title="No payments yet">This account has not sent or received a payment.</EmptyState>
          }
        />
      </Card>
    </>
  );
}
