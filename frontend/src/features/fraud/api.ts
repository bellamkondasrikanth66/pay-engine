import { get } from '@/api/client';
import { decimal, id, instant, money, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

const summarySchema = z.object({
  totalAssessments: z.number(),
  allowedPayments: z.number(),
  blockedPayments: z.number(),
  reviewPayments: z.number(),
  averageRiskScore: decimal.nullable(),
  highRiskPayments: z.number(),
  attemptedAmountBlocked: money,
  attemptedAmountHeld: money,
  currency: z.string(),
  mostTriggeredRules: z.array(z.object({ ruleCode: z.string(), triggered: z.number() })),
  decisionDistribution: z.record(z.string(), decimal),
});

export type FraudSummary = z.infer<typeof summarySchema>;

const alertSchema = z.object({
  id,
  assessmentId: id,
  paymentId: id,
  accountId: id,
  severity: z.string(),
  riskScore: z.number(),
  status: z.string(),
  reason: z.string(),
  createdAt: instant,
});

export type FraudAlert = z.infer<typeof alertSchema>;

export type AlertFilters = {
  decision?: string;
  ruleCode?: string;
  from?: Date;
  to?: Date;
  page: number;
  size: number;
};

export const getFraudSummary = (period: { from: Date; to: Date }, signal?: AbortSignal) =>
  get(summarySchema, '/api/v1/fraud/summary', { query: period, signal });

export const searchAlerts = (filters: AlertFilters, signal?: AbortSignal) =>
  get(pageOf(alertSchema), '/api/v1/fraud/alerts', { query: filters, signal });
