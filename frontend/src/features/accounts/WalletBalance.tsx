import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Skeleton } from '@/components/shared/LoadingSkeleton';

import type { WalletState } from './queries';

/** Says why there is no amount. "Unavailable" must never look like an empty account. */
export function WalletBalance({ wallet, className }: { wallet: WalletState; className?: string }) {
  switch (wallet.kind) {
    case 'available':
      return <MoneyDisplay amount={wallet.balance.balance} className={className} />;
    case 'opening':
      return <span className="text-muted-foreground">Opening wallet</span>;
    case 'missing':
      return <span className="text-muted-foreground">No wallet</span>;
    case 'unavailable':
      return <span className="text-muted-foreground">Not available</span>;
    case 'loading':
      return <Skeleton className="inline-block h-4 w-20 align-middle" />;
  }
}
