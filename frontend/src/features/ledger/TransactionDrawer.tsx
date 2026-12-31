import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';

import { CopyButton } from '@/components/shared/CopyButton';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { ErrorState } from '@/components/shared/ErrorState';
import { Skeleton } from '@/components/shared/LoadingSkeleton';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { DrawerBody, ResponsiveDrawer } from '@/components/shared/ResponsiveDrawer';
import { AccountName } from '@/features/accounts/AccountName';
import { useAccountsById } from '@/features/accounts/queries';
import { formatExactTime } from '@/lib/dates';
import { sumMoney } from '@/lib/money';
import { readable } from '@/lib/text';

import type { LedgerTransaction } from './api';
import { describeSystemAccount } from './entries';
import { transactionQuery } from './queries';

type TransactionDrawerProps = { transactionId: string | null; accountId: string; onClose: () => void };

export function TransactionDrawer({ transactionId, accountId, onClose }: TransactionDrawerProps) {
  // Keeps the content while the drawer slides out.
  const [shown, setShown] = useState(transactionId);
  if (transactionId !== null && transactionId !== shown) {
    setShown(transactionId);
  }
  return (
    <ResponsiveDrawer
      open={transactionId !== null}
      onOpenChange={(open) => !open && onClose()}
      title="Ledger transaction"
      description="Its debits and credits are always equal."
    >
      <DrawerBody>{shown && <Transaction id={shown} accountId={accountId} />}</DrawerBody>
    </ResponsiveDrawer>
  );
}

function Transaction({ id, accountId }: { id: string; accountId: string }) {
  const { data, error, refetch } = useQuery(transactionQuery(id));
  if (data) {
    return <TransactionDetails transaction={data} accountId={accountId} />;
  }
  return error ? (
    <ErrorState title="The transaction could not be loaded" error={error} onRetry={() => void refetch()} />
  ) : (
    <Skeleton className="h-64 w-full" />
  );
}

function TransactionDetails({
  transaction,
  accountId,
}: {
  transaction: LedgerTransaction;
  accountId: string;
}) {
  const { entries } = transaction;
  const accounts = useAccountsById(entries.map((entry) => entry.accountId).filter((id) => id !== null));
  const total = (entryType: string) =>
    sumMoney(entries.filter((entry) => entry.entryType === entryType).map(({ amount }) => amount));

  return (
    <>
      <div>
        <MoneyDisplay amount={transaction.amount} className="text-3xl font-bold tracking-[-0.03em]" />{' '}
        <span className="text-muted-foreground">{transaction.currency}</span>
      </div>
      <table className="w-full text-left">
        <caption className="sr-only">Debits and credits of this transaction</caption>
        <thead className="border-b text-sm text-muted-foreground">
          <tr>
            <th scope="col" className="py-2 font-medium">
              Account
            </th>
            <th scope="col" className="py-2 pl-3 text-right font-medium">
              Debit
            </th>
            <th scope="col" className="py-2 pl-3 text-right font-medium">
              Credit
            </th>
          </tr>
        </thead>
        <tbody className="divide-y">
          {entries.map((entry) => (
            <tr key={`${entry.entryType}-${entry.accountId ?? entry.accountCode}`}>
              <th scope="row" className="py-3 text-left font-normal">
                {entry.accountId ? (
                  <AccountName id={entry.accountId} account={accounts.get(entry.accountId)} withNumber />
                ) : (
                  describeSystemAccount(entry.accountCode ?? '')
                )}
                {entry.accountId === accountId && (
                  <span className="text-sm text-muted-foreground">Selected account</span>
                )}
              </th>
              <td className="py-3 pl-3 text-right">
                {entry.entryType === 'DEBIT' && <MoneyDisplay amount={entry.amount} />}
              </td>
              <td className="py-3 pl-3 text-right">
                {entry.entryType === 'CREDIT' && <MoneyDisplay amount={entry.amount} />}
              </td>
            </tr>
          ))}
        </tbody>
        <tfoot className="border-t font-semibold">
          <tr>
            <th scope="row" className="py-3 text-left">
              Total
            </th>
            <td className="py-3 pl-3 text-right">
              <MoneyDisplay amount={total('DEBIT')} />
            </td>
            <td className="py-3 pl-3 text-right">
              <MoneyDisplay amount={total('CREDIT')} />
            </td>
          </tr>
        </tfoot>
      </table>
      <DetailList className="border-y">
        <Detail label="Type">{readable(transaction.type)}</Detail>
        {transaction.description && <Detail label="Description">{transaction.description}</Detail>}
        <Detail label="Posted">{formatExactTime(transaction.createdAt)}</Detail>
        <Identifier label="Reference" value={transaction.referenceId} />
        <Identifier label="Transaction ID" value={transaction.id} />
        {transaction.reversalOf && <Identifier label="Reverses" value={transaction.reversalOf} />}
      </DetailList>
    </>
  );
}

function Identifier({ label, value }: { label: string; value: string }) {
  return (
    <Detail label={label}>
      <span className="text-sm text-muted-foreground">{value}</span>
      <CopyButton value={value} label={label.toLowerCase()} />
    </Detail>
  );
}
