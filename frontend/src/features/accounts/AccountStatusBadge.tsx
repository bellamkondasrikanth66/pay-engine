import { StatusBadge } from '@/components/shared/StatusBadge';
import { readable } from '@/lib/text';

import type { WalletState } from './queries';

/**
 * An account without a wallet is active for the account service, but cannot send or receive money.
 * That is the more useful information, so it takes the place of "Active".
 */
export function AccountStatusBadge({ status, wallet }: { status: string; wallet?: WalletState }) {
  if (status === 'FROZEN') {
    return <StatusBadge tone="error">Frozen</StatusBadge>;
  }
  if (wallet?.kind === 'opening') {
    return <StatusBadge tone="neutral">Opening wallet</StatusBadge>;
  }
  if (wallet?.kind === 'missing') {
    return <StatusBadge tone="warning">No wallet</StatusBadge>;
  }
  return <StatusBadge tone={status === 'ACTIVE' ? 'success' : 'neutral'}>{readable(status)}</StatusBadge>;
}
