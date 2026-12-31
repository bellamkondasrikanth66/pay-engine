import { CircleAlertIcon, CircleCheckIcon, CircleXIcon, InfoIcon } from 'lucide-react';
import type { ReactNode } from 'react';

import { cn } from '@/lib/utils';

const KINDS = {
  info: { icon: InfoIcon, colours: 'bg-muted text-foreground [&_svg]:text-muted-foreground' },
  success: { icon: CircleCheckIcon, colours: 'bg-success-tint text-foreground [&_svg]:text-success' },
  warning: { icon: CircleAlertIcon, colours: 'bg-warning-tint text-foreground [&_svg]:text-warning' },
  error: { icon: CircleXIcon, colours: 'bg-destructive-tint text-foreground [&_svg]:text-destructive' },
};

type NoticeProps = {
  kind?: keyof typeof KINDS;
  title?: string;
  children?: ReactNode;
  className?: string;
  /** Read out immediately, for something that has just happened. */
  live?: boolean;
};

export function Notice({ kind = 'info', title, children, className, live = false }: NoticeProps) {
  const { icon: Icon, colours } = KINDS[kind];
  return (
    <div
      role={live ? 'alert' : undefined}
      className={cn('flex gap-3 rounded-lg px-4 py-3 text-sm', colours, className)}
    >
      <Icon className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      <div className="min-w-0">
        {title && <p className="font-medium">{title}</p>}
        {children}
      </div>
    </div>
  );
}
