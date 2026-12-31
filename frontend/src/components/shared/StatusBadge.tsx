import { cn } from '@/lib/utils';

export type Tone = 'success' | 'warning' | 'error' | 'info' | 'neutral';

const COLOURS: Record<Tone, string> = {
  success: 'bg-success-tint text-success-text [--dot:var(--status-completed)]',
  warning: 'bg-warning-tint text-warning-text [--dot:var(--status-review)]',
  error: 'bg-destructive-tint text-destructive-text [--dot:var(--status-declined)]',
  info: 'bg-info-tint text-info-text [--dot:var(--status-refunded)]',
  neutral: 'bg-muted text-subtle-foreground [--dot:var(--status-other)]',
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
