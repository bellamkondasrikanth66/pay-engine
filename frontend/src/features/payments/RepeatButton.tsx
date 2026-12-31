import { Button } from '@/components/ui/button';
import { useCountdown } from '@/hooks/useCountdown';

type RepeatButtonProps = {
  label: string;
  busyLabel: string;
  busy: boolean;
  /** The answer that may contain how long the services want us to wait */
  wait: { retryAfter: number | null } | null;
  onClick: () => void;
};

export function RepeatButton({ label, busyLabel, busy, wait, onClick }: RepeatButtonProps) {
  const seconds = useCountdown(wait?.retryAfter ?? null, wait);
  return (
    <Button onClick={onClick} disabled={busy || seconds > 0} aria-busy={busy} className="tabular-nums">
      {busy ? busyLabel : seconds > 0 ? `${label} in ${seconds} s` : label}
    </Button>
  );
}
