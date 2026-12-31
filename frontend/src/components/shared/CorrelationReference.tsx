import { cn } from '@/lib/utils';

import { CopyButton } from './CopyButton';

/** Finds a request in the logs of all services. */
export function CorrelationReference({ id, className }: { id: string | null; className?: string }) {
  if (!id) {
    return null;
  }
  return (
    <p className={cn('inline-flex max-w-full items-center gap-1 text-xs text-muted-foreground', className)}>
      <span className="min-w-0 break-all">Support reference {id}</span>
      <CopyButton value={id} label="support reference" className="size-6" />
    </p>
  );
}
