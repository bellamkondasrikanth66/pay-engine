import { useQuery } from '@tanstack/react-query';
import { BellIcon } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router';

import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';

import { NotificationText } from './NotificationItem';
import { notificationListQuery, notificationSummaryQuery, useMarkAsRead } from './queries';

export function NotificationDropdown() {
  const [open, setOpen] = useState(false);
  const { data: summary } = useQuery(notificationSummaryQuery);
  const unread = summary?.unread ?? 0;
  const count = unread > 99 ? '99+' : String(unread);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button
          variant="ghost"
          size="icon-lg"
          className="relative"
          aria-label={unread > 0 ? `Notifications, ${unread} unread` : 'Notifications'}
        >
          <BellIcon className="size-5" />
          {unread > 0 && (
            <span
              aria-hidden="true"
              className="absolute top-1 left-1/2 flex h-4.5 min-w-4.5 items-center justify-center rounded-full bg-primary px-1 text-[0.6875rem] leading-none font-semibold text-primary-foreground tabular-nums ring-2 ring-background"
            >
              {count}
            </span>
          )}
        </Button>
      </PopoverTrigger>
      <PopoverContent align="end" className="w-[min(24rem,calc(100vw-1.5rem))] p-0">
        <h2 className="border-b px-4 py-3 font-semibold">Notifications</h2>
        <Latest onClose={() => setOpen(false)} />
        <div className="border-t p-2">
          <Button variant="ghost" className="w-full" asChild>
            <Link to="/notifications" onClick={() => setOpen(false)}>
              View all notifications
            </Link>
          </Button>
        </div>
      </PopoverContent>
    </Popover>
  );
}

function Latest({ onClose }: { onClose: () => void }) {
  const { data, error, refetch } = useQuery(notificationListQuery({ page: 0, size: 5 }));
  const { mutate: markAsRead } = useMarkAsRead();

  if (!data) {
    return error ? (
      <ErrorState
        title="Notifications could not be loaded"
        error={error}
        onRetry={() => void refetch()}
        className="py-8"
      />
    ) : (
      <LoadingRows rows={3} />
    );
  }
  if (data.content.length === 0) {
    return (
      <EmptyState title="No notifications yet" className="py-8">
        Payments and refunds create notifications.
      </EmptyState>
    );
  }
  return (
    <ul className="max-h-96 divide-y overflow-y-auto">
      {data.content.map((notification) => (
        <li key={notification.id}>
          <Link
            to={`/payments/${notification.paymentId}`}
            onClick={() => {
              if (notification.readAt === null) {
                markAsRead(notification.id);
              }
              onClose();
            }}
            className="flex px-4 py-3 outline-none hover:bg-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset"
          >
            <NotificationText notification={notification} />
          </Link>
        </li>
      ))}
    </ul>
  );
}
