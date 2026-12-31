import { Detail, DetailList } from '@/components/shared/DetailList';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { AccountName } from '@/features/accounts/AccountName';
import type { Account } from '@/features/accounts/api';
import { useAccountsById } from '@/features/accounts/queries';

import type { PaymentRequest } from '../api';

type PaymentFactsProps = {
  request: Omit<PaymentRequest, 'currency' | 'description'> & {
    currency: string;
    description?: string | null;
  };
  /** Saves a request if the accounts are known already. */
  accounts?: Account[];
};

/** Who pays whom, and how much. The amount is the largest thing on the page. */
export function PaymentFacts({ request, accounts = [] }: PaymentFactsProps) {
  const { sourceAccountId, destinationAccountId, amount, currency, description } = request;
  const found = useAccountsById(accounts.length === 0 ? [sourceAccountId, destinationAccountId] : []);
  const account = (id: string) => accounts.find((candidate) => candidate.id === id) ?? found.get(id);

  return (
    <div>
      <p className="mb-3">
        <MoneyDisplay amount={amount} className="text-3xl font-bold tracking-[-0.03em]" />{' '}
        <span className="text-muted-foreground">{currency}</span>
      </p>
      <DetailList className="border-y">
        <Detail label="From">
          <AccountName id={sourceAccountId} account={account(sourceAccountId)} withNumber />
        </Detail>
        <Detail label="To">
          <AccountName id={destinationAccountId} account={account(destinationAccountId)} withNumber />
        </Detail>
        {description && <Detail label="Description">{description}</Detail>}
      </DetailList>
    </div>
  );
}
