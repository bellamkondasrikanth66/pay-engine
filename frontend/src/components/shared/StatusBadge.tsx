import { cn } from '@/lib/utils';

export type Tone = 'success' | 'warning' | 'error' | 'neutral' | 'brand';

const COLOURS: Record<Tone, string> = {
  success: 'bg-success-tint text-success-text [--dot:var(--success)]',
  warning: 'bg-warning-tint text-warning-text [--dot:var(--warning)]',
  error: 'bg-destructive-tint text-destructive-text [--dot:var(--destructive)]',
  neutral: 'bg-muted text-subtle-foreground [--dot:var(--chart-3)]',
  brand: 'bg-brand-tint text-brand-text [--dot:var(--primary)]',
};

/** The words carry the meaning. The colour only makes it faster to find. */
export function StatusBadge({
  tone,
  children,
  className,
}: {
  tone: Tone;
  children: string;
  className?: string;
}) {
  return (
    <span
      className={cn(
        'inline-flex h-6.5 items-center gap-1.5 rounded-md px-2 text-sm font-medium whitespace-nowrap',
        COLOURS[tone],
        className,
      )}
    >
      <span className="size-1.75 rounded-full bg-(--dot)" aria-hidden="true" />
      {children}
    </span>
  );
}
