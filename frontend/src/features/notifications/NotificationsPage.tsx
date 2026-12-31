import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';

import { Card } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { PageHeader } from '@/components/shared/PageHeader';
import { Pagination } from '@/components/shared/Pagination';
import { Button } from '@/components/ui/button';
import { readPage } from '@/lib/pages';
import { cn } from '@/lib/utils';

import type { Notification } from './api';
import { NotificationText } from './NotificationItem';
import { notificationListQuery, notificationSummaryQuery, useMarkAsRead } from './queries';

const PAGE_SIZE = 20;

const FILTERS = [
  { key: 'all', label: 'All', read: undefined, empty: 'No notifications yet' },
  { key: 'unread', label: 'Unread', read: false, empty: 'No unread notifications' },
  { key: 'read', label: 'Read', read: true, empty: 'No read notifications' },
] as const;

export function NotificationsPage() {
  const [params, setParams] = useSearchParams();
  const filter = FILTERS.find(({ key }) => key === params.get('show')) ?? FILTERS[0];
  const { data: summary } = useQuery(notificationSummaryQuery);
  const { data, error, refetch, isFetching, isPlaceholderData } = useQuery(
    notificationListQuery({ read: filter.read, page: readPage(params), size: PAGE_SIZE }),
  );
  const { mutate: markAsRead, variables: marking, isPending } = useMarkAsRead();
  const counts = { all: summary?.total, unread: summary?.unread, read: summary?.read };

  return (
    <>
      <PageHeader
        title="Notifications"
        description="What customers would be told about their payments. Nothing is sent outside this sandbox."
      />
      <Card aria-label="Notifications" className="overflow-hidden">
        <div role="group" aria-label="Show" className="flex gap-1.5 border-b p-3 sm:px-6">
          {FILTERS.map(({ key, label }) => (
            <Button
              key={key}
              variant="ghost"
              size="sm"
              aria-pressed={key === filter.key}
              onClick={() => setParams(key === 'all' ? {} : { show: key })}
              className={cn(key === filter.key && 'bg-brand-tint text-brand-text hover:bg-brand-tint')}
            >
              {label}
              {counts[key] !== undefined && (
                <span className="font-normal tabular-nums">{counts[key].toLocaleString('en-US')}</span>
              )}
            </Button>
          ))}
        </div>
        {data ? (
          data.content.length > 0 ? (
            <>
              <ul
                aria-busy={isPlaceholderData}
                className={cn('divide-y transition-opacity', isPlaceholderData && 'opacity-60')}
              >
                {data.content.map((notification) => (
                  <NotificationRow
                    key={notification.id}
                    notification={notification}
                    busy={isPending && marking === notification.id}
                    onRead={() => markAsRead(notification.id)}
                  />
                ))}
              </ul>
              <Pagination
                {...data}
                label="notifications"
                onPageChange={(page) =>
                  setParams({
                    ...(filter.key !== 'all' && { show: filter.key }),
                    ...(page > 0 && { page: String(page + 1) }),
                  })
                }
              />
            </>
          ) : (
            <EmptyState title={filter.empty}>
              {filter.key === 'all' && 'Payments and refunds create notifications.'}
            </EmptyState>
          )
        ) : error ? (
          <ErrorState
            title="Notifications could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        ) : (
          <LoadingRows rows={8} />
        )}
      </Card>
    </>
  );
}

type NotificationRowProps = { notification: Notification; busy: boolean; onRead: () => void };

function NotificationRow({ notification, busy, onRead }: NotificationRowProps) {
  return (
    <li className="flex flex-wrap items-start justify-between gap-x-6 gap-y-3 px-4 py-4 sm:px-6">
      <div className="flex min-w-0 max-sm:basis-full sm:flex-1">
        <NotificationText notification={notification} />
      </div>
      <div className="flex gap-2 max-sm:pl-5">
        {notification.readAt === null && (
          <Button variant="ghost" size="sm" onClick={onRead} disabled={busy}>
            Mark as read
            <span className="sr-only">: {notification.title}</span>
          </Button>
        )}
        <Button variant="outline" size="sm" asChild>
          <Link to={`/payments/${notification.paymentId}`}>
            View payment<span className="sr-only">: {notification.title}</span>
          </Link>
        </Button>
      </div>
    </li>
  );
}
