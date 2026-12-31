import type { ComponentProps, ReactNode } from 'react';

import { cn } from '@/lib/utils';

export function Card({ className, ...props }: ComponentProps<'section'>) {
  return <section className={cn('rounded-xl border bg-card shadow-card', className)} {...props} />;
}

/** The heading row of a card, with controls on the right that wrap below it on small screens. */
export function CardHeader({
  title,
  id,
  description,
  children,
  className,
}: {
  title: string;
  id?: string;
  description?: ReactNode;
  children?: ReactNode;
  className?: string;
}) {
  return (
    <div
      className={cn(
        'flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-4 py-4 sm:px-6',
        className,
      )}
    >
      <div className="min-w-0">
        <h2 id={id} className="text-lg leading-6 font-semibold tracking-[-0.02em]">
          {title}
        </h2>
        {description && <p className="mt-0.5 text-sm text-muted-foreground">{description}</p>}
      </div>
      {children}
    </div>
  );
}
