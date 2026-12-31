import type { ReactNode } from 'react';
import { Link, type To } from 'react-router';

import { cn } from '@/lib/utils';

type RowLinkProps = { to: To; state?: unknown; label?: string; className?: string; children: ReactNode };

/**
 * One real link that covers its whole row. The row can be clicked anywhere and still works with the
 * keyboard, in a new tab and with a screen reader. Buttons in the row need "relative" to stay above it.
 */
export function RowLink({ to, state, label, className, children }: RowLinkProps) {
  return (
    <Link
      to={to}
      state={state}
      aria-label={label}
      className={cn(
        'outline-none after:absolute after:inset-0 focus-visible:after:ring-2 focus-visible:after:ring-ring focus-visible:after:ring-inset',
        className,
      )}
    >
      {children}
    </Link>
  );
}
