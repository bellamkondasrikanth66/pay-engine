import { ChevronRightIcon } from 'lucide-react';
import { useMemo } from 'react';
import { useLocation } from 'react-router';

import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { type Column, DataTable } from '@/components/tables/DataTable';
import { RowLink } from '@/components/tables/RowLink';
import { AccountName } from '@/features/accounts/AccountName';
import type { Account } from '@/features/accounts/api';
import { useAccountsById } from '@/features/accounts/queries';
import { formatDay, formatTime } from '@/lib/dates';

import type { Payment } from './api';
import { PaymentStatusBadge } from './PaymentStatusBadge';

type PaymentTableProps = {
  caption: string;
  payments: Payment[];
  stale: boolean;
  /** The overview shows only who received a payment. */
  withSource?: boolean;
};

export function PaymentTable({ caption, payments, stale, withSource = false }: PaymentTableProps) {
  const location = useLocation();
  // The details link back to exactly this list, with its filters and page.
  const back = `${location.pathname}${location.search}`;
  const accounts = useAccountsById(
    payments.flatMap((payment) => [payment.destinationAccountId, payment.sourceAccountId]),
  );
  const columns = useMemo(() => createColumns(accounts, withSource, back), [accounts, withSource, back]);

  return (
    <DataTable
      caption={caption}
      columns={columns}
      rows={payments}
      rowKey={(payment) => payment.id}
      stale={stale}
      renderCard={(payment) => (
        <div className="flex items-start justify-between gap-4">
          <div className="min-w-0 space-y-0.5">
            <RowLink to={`/payments/${payment.id}`} state={{ back }} className="font-medium">
              <span className="font-normal text-muted-foreground">To </span>
              <AccountName
                id={payment.destinationAccountId}
                account={accounts.get(payment.destinationAccountId)}
              />
            </RowLink>
            {withSource && (
              <p className="text-sm text-muted-foreground">
                From{' '}
                <AccountName id={payment.sourceAccountId} account={accounts.get(payment.sourceAccountId)} />
              </p>
            )}
            <p className="text-sm text-muted-foreground">{payment.paymentReference}</p>
            <p className="text-sm text-muted-foreground">
              {formatDay(payment.createdAt)}, {formatTime(payment.createdAt)}
            </p>
          </div>
          <div className="flex shrink-0 flex-col items-end gap-2">
            <MoneyDisplay amount={payment.amount} className="font-semibold" />
            <PaymentStatusBadge status={payment.status} />
          </div>
        </div>
      )}
    />
  );
}

/** The proportions of the overview. The list with both accounts divides its space by the content. */
const WIDTHS = { amount: 'w-[19%]', status: 'w-[22%]', recipient: 'w-[21%]', reference: 'w-[17%]' };

function createColumns(accounts: Map<string, Account>, withSource: boolean, back: string): Column<Payment>[] {
  const width = (column: keyof typeof WIDTHS) => ({
    meta: { className: withSource ? undefined : WIDTHS[column] },
  });
  const accountColumn = (
    header: string,
    field: 'sourceAccountId' | 'destinationAccountId',
  ): Column<Payment> => ({
    id: field,
    header,
    cell: ({ row }) => (
      <AccountName
        id={row.original[field]}
        account={accounts.get(row.original[field])}
        withNumber={withSource}
      />
    ),
    ...width('recipient'),
  });

  return [
    {
      id: 'amount',
      header: 'Amount',
      cell: ({ row }) => <MoneyDisplay amount={row.original.amount} className="font-semibold" />,
      ...width('amount'),
    },
    {
      id: 'status',
      header: 'Status',
      cell: ({ row }) => <PaymentStatusBadge status={row.original.status} />,
      ...width('status'),
    },
    ...(withSource ? [accountColumn('Source', 'sourceAccountId')] : []),
    accountColumn(withSource ? 'Destination' : 'Recipient', 'destinationAccountId'),
    {
      id: 'reference',
      header: 'Reference',
      cell: ({ row }) => (
        <RowLink
          to={`/payments/${row.original.id}`}
          state={{ back }}
          className="text-sm whitespace-nowrap text-muted-foreground"
        >
          {row.original.paymentReference}
        </RowLink>
      ),
      ...width('reference'),
    },
    {
      id: 'date',
      header: 'Date',
      cell: ({ row }) => (
        <span className="whitespace-nowrap">
          {formatDay(row.original.createdAt)}
          <span className="ml-2 text-sm text-muted-foreground max-lg:hidden">
            {formatTime(row.original.createdAt)}
          </span>
        </span>
      ),
    },
    {
      id: 'open',
      header: () => <span className="sr-only">Details</span>,
      cell: () => <ChevronRightIcon className="ml-auto size-4 text-muted-foreground" aria-hidden="true" />,
      meta: { className: 'w-16' },
    },
  ];
}
