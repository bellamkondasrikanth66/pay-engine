import { formatMoney } from '@/lib/money';
import { cn } from '@/lib/utils';

/** Shows an exact amount. It never wraps and is never cut off. */
export function MoneyDisplay({ amount, className }: { amount: string; className?: string }) {
  return <span className={cn('whitespace-nowrap tabular-nums', className)}>{formatMoney(amount)}</span>;
}
