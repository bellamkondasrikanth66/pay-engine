import { type Answer, get, post, type Query } from '@/api/client';
import { decimal, id, instant, money, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

export const paymentSchema = z.object({
  id,
  paymentReference: z.string(),
  sourceAccountId: id,
  destinationAccountId: id,
  amount: money,
  currency: z.string(),
  description: z.string().nullable(),
  status: z.string(),
  failureCode: z.string().nullable(),
  failureReason: z.string().nullable(),
  createdAt: instant,
  updatedAt: instant,
  completedAt: instant.nullable(),
});

export type Payment = z.infer<typeof paymentSchema>;

const historyEntrySchema = z.object({
  previousStatus: z.string().nullable(),
  newStatus: z.string(),
  reasonCode: z.string().nullable(),
  description: z.string().nullable(),
  correlationId: z.string().nullable(),
  occurredAt: instant,
});

export type HistoryEntry = z.infer<typeof historyEntrySchema>;

export const refundSchema = z.object({
  id,
  refundReference: z.string(),
  paymentId: id,
  amount: money,
  currency: z.string(),
  reason: z.string(),
  status: z.string(),
  failureCode: z.string().nullable(),
  failureReason: z.string().nullable(),
  createdAt: instant,
  updatedAt: instant,
  completedAt: instant.nullable(),
});

export type Refund = z.infer<typeof refundSchema>;

const summarySchema = z.object({
  totalPayments: z.number(),
  completedPayments: z.number(),
  refundedPayments: z.number(),
  rejectedPayments: z.number(),
  failedPayments: z.number(),
  pendingPayments: z.number(),
  manualReviewPayments: z.number(),
  fraudReviewPayments: z.number(),
  totalProcessedAmount: money,
  totalRefundedAmount: money,
  netProcessedAmount: money,
  currency: z.string(),
  successRate: decimal.nullable(),
});

export type PaymentSummary = z.infer<typeof summarySchema>;

const timelineSchema = z.array(
  z.object({
    start: instant,
    totalPayments: z.number(),
    reviewPayments: z.number(),
    processedAmount: money,
    refundedAmount: money,
    netAmount: money,
  }),
);

export type TimelineEntry = z.infer<typeof timelineSchema>[number];

export type PaymentFilters = {
  status?: readonly string[];
  accountId?: readonly string[];
  reference?: string;
  from?: Date;
  to?: Date;
  minAmount?: string;
  maxAmount?: string;
  page: number;
  size: number;
};

export type PaymentRequest = {
  sourceAccountId: string;
  destinationAccountId: string;
  /** Exact text such as "200.00", because a number could be rounded on the way. */
  amount: string;
  currency: 'USD';
  description?: string;
};

const PAYMENTS = '/api/v1/payments';

export const searchPayments = (filters: PaymentFilters, signal?: AbortSignal) =>
  get(pageOf(paymentSchema), PAYMENTS, { query: filters satisfies Query, signal });

export const getPayment = (paymentId: string, signal?: AbortSignal) =>
  get(paymentSchema, `${PAYMENTS}/${paymentId}`, { signal });

export const getPaymentHistory = (paymentId: string, signal?: AbortSignal) =>
  get(z.array(historyEntrySchema), `${PAYMENTS}/${paymentId}/history`, { signal });

export const getRefunds = (paymentId: string, signal?: AbortSignal) =>
  get(z.array(refundSchema), `${PAYMENTS}/${paymentId}/refunds`, { signal });

export const getPaymentSummary = (period: { from: Date; to: Date }, signal?: AbortSignal) =>
  get(summarySchema, `${PAYMENTS}/summary`, { query: period, signal });

export const getPaymentTimeline = (
  period: { from: Date; to: Date; interval: 'DAY' | 'HOUR'; timeZone: string },
  signal?: AbortSignal,
) => get(timelineSchema, `${PAYMENTS}/timeline`, { query: period, signal });

export const createPayment = (request: PaymentRequest, idempotencyKey: string): Promise<Answer<Payment>> =>
  post(paymentSchema, PAYMENTS, { body: request, idempotencyKey });

export const createRefund = (
  paymentId: string,
  request: { reason: string },
  idempotencyKey: string,
): Promise<Answer<Refund>> =>
  post(refundSchema, `${PAYMENTS}/${paymentId}/refund`, { body: request, idempotencyKey });
