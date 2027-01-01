import { HistoryIcon, type LucideIcon, RadioIcon, ZapIcon } from 'lucide-react';

import { cn } from '@/lib/utils';

import type { ExecutionType } from './api';
import { EXECUTION_TYPES } from './status';

const LOOKS: Record<ExecutionType, { icon: LucideIcon; colours: string }> = {
  LIVE: { icon: RadioIcon, colours: 'bg-info-tint text-info-text' },
  CONTROLLED_FAILURE: { icon: ZapIcon, colours: 'bg-warning-tint text-warning-text' },
  RECORDED: {
    icon: HistoryIcon,
    colours: 'border border-dashed border-input bg-muted text-subtle-foreground',
  },
};

/** Says whether something really happens. The words and the icon make the difference, not only the colour. */
export function ExecutionLabel({ type, className }: { type: ExecutionType; className?: string }) {
  const { icon: Icon, colours } = LOOKS[type];
  return (
    <span
      title={EXECUTION_TYPES[type].text}
      className={cn(
        'inline-flex h-6.5 shrink-0 items-center gap-1.5 rounded-md px-2 text-sm font-medium whitespace-nowrap',
        colours,
        className,
      )}
    >
      <Icon className="size-3.5" aria-hidden="true" />
      {EXECUTION_TYPES[type].label}
    </span>
  );
}
