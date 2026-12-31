import { cn } from '@/lib/utils';

/** Reminds everybody that no real money is involved. */
export function SandboxBadge({ className }: { className?: string }) {
  return (
    <span
      title="Simulated payments with virtual money"
      className={cn(
        'inline-flex h-7.5 items-center gap-1.5 rounded-full bg-brand-tint px-2.5 font-medium text-brand-text',
        className,
      )}
    >
      <span className="size-1.75 rounded-full bg-primary" aria-hidden="true" />
      Sandbox
    </span>
  );
}
