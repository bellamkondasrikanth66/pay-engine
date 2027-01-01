import {
  CheckIcon,
  CopyIcon,
  EllipsisIcon,
  HourglassIcon,
  type LucideIcon,
  Undo2Icon,
  XIcon,
} from 'lucide-react';

import type { FlowTone } from './model';

type Look = {
  icon: LucideIcon | null;
  label: string;
  tile: string;
  badge: string;
  note: string;
  line: string;
};

/** A symbol and a text belong to every colour. */
export const TONES: Record<FlowTone, Look> = {
  idle: {
    icon: null,
    label: '',
    tile: 'bg-card text-muted-foreground',
    badge: '',
    note: 'text-muted-foreground',
    line: 'text-muted-foreground/45',
  },
  working: {
    icon: EllipsisIcon,
    label: 'In progress',
    tile: 'border-primary/50 bg-brand-tint text-brand-text',
    badge: 'bg-primary text-primary-foreground',
    note: 'text-brand-text',
    line: 'text-primary',
  },
  done: {
    icon: CheckIcon,
    label: 'Done',
    tile: 'border-success/40 bg-success-tint text-success-text',
    badge: 'bg-success-text text-card',
    note: 'text-success-text',
    line: 'text-(--status-completed)',
  },
  repeated: {
    icon: CopyIcon,
    label: 'Duplicate',
    tile: 'border-dashed border-input bg-muted text-subtle-foreground',
    badge: 'bg-subtle-foreground text-card',
    note: 'text-subtle-foreground',
    line: 'text-(--status-other)',
  },
  pending: {
    icon: HourglassIcon,
    label: 'Waiting',
    tile: 'border-warning/40 bg-warning-tint text-warning-text',
    badge: 'bg-warning-text text-card',
    note: 'text-warning-text',
    line: 'text-(--status-review)',
  },
  rejected: {
    icon: XIcon,
    label: 'Stopped',
    tile: 'border-destructive/40 bg-destructive-tint text-destructive-text',
    badge: 'bg-destructive-text text-card',
    note: 'text-destructive-text',
    line: 'text-(--status-declined)',
  },
  refunded: {
    icon: Undo2Icon,
    label: 'Reversed',
    tile: 'border-info-text/30 bg-info-tint text-info-text',
    badge: 'bg-info-text text-card',
    note: 'text-info-text',
    line: 'text-(--status-refunded)',
  },
};
