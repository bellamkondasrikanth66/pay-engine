import type { ReactNode } from 'react';

import { formatDay, formatTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { Notification } from './api';

/** The text of one notification. An unread one has a dot, stronger text and a hidden word. */
export function NotificationText({
  notification,
  children,
}: {
  notification: Notification;
  children?: ReactNode;
}) {
  const unread = notification.readAt === null;
  return (
    <span className="flex min-w-0 flex-1 gap-3">
      <span
        aria-hidden="true"
        className={cn('mt-1.75 size-2 shrink-0 rounded-full', unread ? 'bg-primary' : 'bg-transparent')}
      />
      <span className="min-w-0 flex-1">
        <span className={cn('block', unread && 'font-semibold')}>
          {unread && <span className="sr-only">Unread: </span>}
          {notification.title}
        </span>
        <span className="mt-0.5 block text-sm wrap-anywhere text-muted-foreground">
          {notification.message}
        </span>
        <span className="mt-1 block text-xs text-muted-foreground">
          {formatDay(notification.occurredAt)}, {formatTime(notification.occurredAt)}
        </span>
        {children}
      </span>
    </span>
  );
}
