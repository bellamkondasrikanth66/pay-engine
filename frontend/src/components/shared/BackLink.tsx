import { ArrowLeftIcon } from 'lucide-react';
import { Link, useLocation } from 'react-router';

type BackLinkProps = { to: string; children: string };

/** Leads back to the list exactly as it was, including its filters and page. */
export function BackLink({ to, children }: BackLinkProps) {
  const state: unknown = useLocation().state;
  const back =
    typeof state === 'object' && state !== null && 'back' in state && typeof state.back === 'string'
      ? state.back
      : to;
  // Only an address of this kind of list. The details can also be opened from other pages.
  const target = back === to || back.startsWith(`${to}?`) ? back : to;
  return (
    <Link
      to={target}
      className="focus-ring mb-4 inline-flex items-center gap-1.5 rounded-sm text-sm font-medium text-muted-foreground hover:text-foreground"
    >
      <ArrowLeftIcon className="size-4" aria-hidden="true" /> {children}
    </Link>
  );
}
