import { keepPreviousData, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import type { Page } from '@/api/schemas';

import {
  getNotificationSummary,
  markAsRead,
  type Notification,
  type NotificationFilters,
  searchNotifications,
} from './api';

export const notificationKeys = {
  all: ['notifications'] as const,
  lists: ['notifications', 'list'] as const,
  summary: ['notifications', 'summary'] as const,
};

/** Once a minute is enough for a badge, and only while the tab is visible. */
const BADGE_INTERVAL_MS = 60_000;

export const notificationSummaryQuery = queryOptions({
  queryKey: notificationKeys.summary,
  queryFn: ({ signal }) => getNotificationSummary(signal),
  refetchInterval: BADGE_INTERVAL_MS,
});

export const notificationListQuery = (filters: NotificationFilters) =>
  queryOptions({
    queryKey: [...notificationKeys.lists, filters],
    queryFn: ({ signal }) => searchNotifications(filters, signal),
    placeholderData: keepPreviousData,
  });

export function useMarkAsRead() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => (await markAsRead(id)).data,
    onSuccess: (updated) => {
      // The lists keep their rows. Otherwise, "Unread" would lose the one that was just clicked.
      queryClient.setQueriesData<Page<Notification>>(
        { queryKey: notificationKeys.lists },
        (page) =>
          page && { ...page, content: page.content.map((item) => (item.id === updated.id ? updated : item)) },
      );
      void queryClient.invalidateQueries({ queryKey: notificationKeys.summary });
    },
    onError: () => {
      toast.error('The notification could not be marked as read. Try again.');
    },
  });
}
