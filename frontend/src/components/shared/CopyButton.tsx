import { CheckIcon, CopyIcon } from 'lucide-react';

import { useCopy } from '@/hooks/useCopy';
import { cn } from '@/lib/utils';

type CopyButtonProps = {
  value: string;
  /** What is copied, as in "account number" */
  label: string;
  className?: string;
};

export function CopyButton({ value, label, className }: CopyButtonProps) {
  const { copied, copy } = useCopy();
  return (
    <button
      type="button"
      aria-label={`Copy ${label}`}
      onClick={() => void copy(value)}
      className={cn(
        'focus-ring relative inline-flex size-7 shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-muted hover:text-foreground',
        className,
      )}
    >
      {copied ? <CheckIcon className="size-3.5 text-success" /> : <CopyIcon className="size-3.5" />}
      <span role="status" className="sr-only">
        {copied ? 'Copied' : ''}
      </span>
    </button>
  );
}
