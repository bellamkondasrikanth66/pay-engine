import { cn } from '@/lib/utils';

import type { Account } from './api';

/** The owner of an account, or the beginning of its ID if the name is not known (yet). */
export function AccountName({
  id,
  account,
  withNumber = false,
}: {
  id: string;
  account: Account | undefined;
  withNumber?: boolean;
}) {
  if (!account) {
    return <span className="text-muted-foreground">Account {id.slice(0, 8)}</span>;
  }
  return (
    <span className={cn(withNumber && 'block min-w-0')}>
      <span className="wrap-anywhere">{account.customerName}</span>
      {withNumber && (
        <span className="block text-sm text-muted-foreground md:max-lg:in-[td]:hidden">
          {account.accountNumber}
        </span>
      )}
    </span>
  );
}
