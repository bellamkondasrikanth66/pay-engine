import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link, useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { BackLink } from '@/components/shared/BackLink';
import { Card, CardHeader } from '@/components/shared/Card';
import { CopyButton } from '@/components/shared/CopyButton';
import { CorrelationReference } from '@/components/shared/CorrelationReference';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage, Skeleton } from '@/components/shared/LoadingSkeleton';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { StatusBadge } from '@/components/shared/StatusBadge';
import { Button } from '@/components/ui/button';
import { AccountName } from '@/features/accounts/AccountName';
import type { Account } from '@/features/accounts/api';
import { useAccountsById } from '@/features/accounts/queries';
import { formatExactTime } from '@/lib/dates';

import type { Payment, Refund } from '../api';
import { PaymentStatusBadge } from '../PaymentStatusBadge';
import { paymentHistoryQuery, paymentQuery, refundsQuery } from '../queries';
import { pendingRefundStore } from '../recovery';
import { RefundDialog } from '../refund/RefundDialog';
import { describeRefundStatus } from '../refund/status';
import { canBeRefunded, describePaymentStatus, isHeld, isInProgress } from '../status';
import { useRefreshOnChange } from '../useRefreshOnChange';
import { TransactionTimeline } from './TransactionTimeline';

export function PaymentDetailsPage() {
  const { id = '' } = useParams();
  const { data: payment, error, refetch, isFetching } = useQuery(paymentQuery(id));

  if (payment) {
    return <PaymentDetails key={payment.id} payment={payment} />;
  }
  if (!error) {
    return <LoadingPage />;
  }
  const missing = error instanceof ApiError && (error.isNotFound || error.status === 400);
  return (
    <>
      <BackLink to="/payments">Payments</BackLink>
      <PageHeader title="Payment" />
      <Card>
        {missing ? (
          <EmptyState title="Payment not found">There is no payment with this ID.</EmptyState>
        ) : (
          <ErrorState
            title="The payment could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        )}
      </Card>
    </>
  );
}

function PaymentDetails({ payment }: { payment: Payment }) {
  const { id, status, sourceAccountId, destinationAccountId } = payment;
  useRefreshOnChange(status);
  const accounts = useAccountsById([sourceAccountId, destinationAccountId]);
  const history = useQuery(paymentHistoryQuery(id, status));
  const refunds = useQuery(refundsQuery(id, status));
  const unfinishedRefund = useMemo(() => pendingRefundStore(id).read() !== null, [id]);
  const [refunding, setRefunding] = useState(unfinishedRefund);
  const { explanation } = describePaymentStatus(status);
  const correlationId = history.data?.find((entry) => entry.correlationId)?.correlationId ?? null;

  return (
    <>
      <BackLink to="/payments">Payments</BackLink>
      <PageHeader
        documentTitle={payment.paymentReference}
        title={<MoneyDisplay amount={payment.amount} />}
        description={
          <span className="mt-1.5 flex flex-wrap items-center gap-x-3 gap-y-2">
            <PaymentStatusBadge status={status} />
            <span className="inline-flex items-center gap-1">
              {payment.paymentReference}
              <CopyButton value={payment.paymentReference} label="payment reference" />
            </span>
          </span>
        }
      >
        {(canBeRefunded(status) || unfinishedRefund) && (
          <Button variant="outline" onClick={() => setRefunding(true)}>
            Refund payment
          </Button>
        )}
      </PageHeader>

      {(isInProgress(status) || isHeld(status) || payment.failureReason) && (
        <Notice
          kind={payment.failureReason && !isInProgress(status) && !isHeld(status) ? 'error' : 'warning'}
          title={explanation}
          className="mb-5"
        >
          {payment.failureReason && !isHeld(status) && <p>{payment.failureReason}</p>}
        </Notice>
      )}

      <div className="grid items-start gap-4.5 lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <div className="space-y-4.5">
          <Card aria-labelledby="details-title">
            <CardHeader title="Details" id="details-title" />
            <DetailList className="border-t px-4 sm:px-6">
              <Detail label="From">
                <AccountLink id={sourceAccountId} account={accounts.get(sourceAccountId)} />
              </Detail>
              <Detail label="To">
                <AccountLink id={destinationAccountId} account={accounts.get(destinationAccountId)} />
              </Detail>
              <Detail label="Amount">
                <MoneyDisplay amount={payment.amount} className="font-medium" /> {payment.currency}
              </Detail>
              <Detail label="Description">{payment.description ?? 'None'}</Detail>
              <Detail label="Created">{formatExactTime(payment.createdAt)}</Detail>
              <Detail label="Last change">{formatExactTime(payment.updatedAt)}</Detail>
              {payment.completedAt && (
                <Detail label="Completed">{formatExactTime(payment.completedAt)}</Detail>
              )}
              <Detail label="Payment ID">
                <span className="text-sm">{id}</span>
                <CopyButton value={id} label="payment ID" />
              </Detail>
            </DetailList>
          </Card>
          <Refunds query={refunds} />
        </div>

        <Card aria-labelledby="history-title">
          <CardHeader title="History" id="history-title" />
          <div className="border-t p-4 sm:p-6">
            {history.data ? (
              <TransactionTimeline entries={history.data} />
            ) : history.error ? (
              <ErrorState
                title="The history could not be loaded"
                error={history.error}
                onRetry={() => void history.refetch()}
              />
            ) : (
              <Skeleton className="h-48 w-full" />
            )}
            <CorrelationReference id={correlationId} className="mt-6" />
          </div>
        </Card>
      </div>

      <RefundDialog
        payment={payment}
        payer={accounts.get(sourceAccountId)?.customerName ?? 'the payer'}
        recipient={accounts.get(destinationAccountId)?.customerName ?? 'the recipient'}
        open={refunding}
        onOpenChange={setRefunding}
      />
    </>
  );
}

function AccountLink({ id, account }: { id: string; account: Account | undefined }) {
  return (
    <Link to={`/accounts/${id}`} className="focus-ring rounded-sm font-medium hover:underline">
      <AccountName id={id} account={account} withNumber />
    </Link>
  );
}

type RefundsProps = { query: { data?: Refund[]; error: unknown; refetch: () => unknown } };

/** Shown only if there is something to show. Most payments are never refunded. */
function Refunds({ query: { data, error, refetch } }: RefundsProps) {
  if (!data) {
    return error ? (
      <Card>
        <ErrorState title="Refunds could not be loaded" error={error} onRetry={() => void refetch()} />
      </Card>
    ) : null;
  }
  if (data.length === 0) {
    return null;
  }
  return (
    <Card aria-labelledby="refunds-title">
      <CardHeader title="Refunds" id="refunds-title" />
      <ul className="divide-y border-t">
        {data.map((refund) => {
          const { label, tone, explanation } = describeRefundStatus(refund.status);
          return (
            <li key={refund.id} className="flex items-start justify-between gap-4 px-4 py-4 sm:px-6">
              <div className="min-w-0 space-y-0.5 text-sm text-muted-foreground">
                <p className="text-base font-medium text-foreground">{refund.refundReference}</p>
                <p className="wrap-anywhere">{refund.reason}</p>
                <p>{refund.failureReason ?? explanation}</p>
                <p>{formatExactTime(refund.completedAt ?? refund.createdAt)}</p>
              </div>
              <div className="flex shrink-0 flex-col items-end gap-2">
                <MoneyDisplay amount={refund.amount} className="font-semibold" />
                <StatusBadge tone={tone}>{label}</StatusBadge>
              </div>
            </li>
          );
        })}
      </ul>
    </Card>
  );
}
