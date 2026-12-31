import type { ReactNode } from 'react';

import { cn } from '@/lib/utils';

import { Card } from './Card';

type StatisticProps = { label: string; children: ReactNode; note?: ReactNode; className?: string };

export function Statistic({ label, children, note, className }: StatisticProps) {
  return (
    <Card aria-label={label} className={cn('flex min-w-0 flex-col p-4 sm:px-5.75 sm:py-4.75', className)}>
      <p className="font-medium text-muted-foreground">{label}</p>
      <p className="mt-1.5 text-2xl leading-9 font-bold tracking-[-0.03em] tabular-nums">{children}</p>
      {note && <p className="mt-1 text-sm text-muted-foreground">{note}</p>}
    </Card>
  );
}
