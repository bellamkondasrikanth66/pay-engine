import type { ReactNode } from 'react';

import { cn } from '@/lib/utils';

export function SandboxBadge({ className, children }: { className?: string; children?: ReactNode }) {
  return (
    <span
      className={cn(
        'inline-flex h-7.5 items-center gap-1.5 rounded-full bg-brand-tint px-2.5 font-medium text-brand-text',
        className,
      )}
    >
      <span className="size-1.75 rounded-full bg-primary" aria-hidden="true" />
      Sandbox
      {children}
    </span>
  );
}
