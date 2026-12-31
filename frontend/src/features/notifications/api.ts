import { get, patch } from '@/api/client';
import { id, instant, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

const notificationSchema = z.object({
  id,
  accountId: id,
  paymentId: id,
  refundId: id.nullable(),
  type: z.string(),
  title: z.string(),
  message: z.string(),
  status: z.string(),
  occurredAt: instant,
  createdAt: instant,
  readAt: instant.nullable(),
});

export type Notification = z.infer<typeof notificationSchema>;

const summarySchema = z.object({
  total: z.number(),
  unread: z.number(),
  read: z.number(),
  byType: z.record(z.string(), z.number()),
});

export type NotificationFilters = { read?: boolean; page: number; size: number };

export const searchNotifications = (filters: NotificationFilters, signal?: AbortSignal) =>
  get(pageOf(notificationSchema), '/api/v1/notifications', { query: filters, signal });

export const getNotificationSummary = (signal?: AbortSignal) =>
  get(summarySchema, '/api/v1/notifications/summary', { signal });

export const markAsRead = (notificationId: string) =>
  patch(notificationSchema, `/api/v1/notifications/${notificationId}/read`);
