import { queryOptions } from '@tanstack/react-query';

import { get } from '@/api/client';
import { instant, money } from '@/api/schemas';
import * as z from '@/lib/zod';

const amounts = z.array(z.object({ currency: z.string(), amount: money }));

const summarySchema = z.object({
  clean: z.boolean(),
  paymentsExamined: z.number(),
  ledgerTransactionsExamined: z.number(),
  matchedPayments: z.number(),
  matchedReversals: z.number(),
  expectedWithoutCounterpart: z.number(),
  pendingVerification: z.number(),
  confirmedDiscrepancies: z.number(),
  highSeverityFindings: z.number(),
  inconclusiveRecords: z.number(),
  acknowledgedExceptions: z.number(),
  acknowledgedTestArtifacts: z.number(),
  openCases: z.number(),
  resolvedCases: z.number(),
  acknowledgedCases: z.number(),
  amountsUnderInvestigation: amounts,
  inconclusiveAmounts: amounts,
  acknowledgedExceptionAmounts: amounts,
  acknowledgedTestArtifactAmounts: amounts,
  lastSuccessfulRunAt: instant.nullable(),
  lastFullRunAt: instant.nullable(),
  latestRunResult: z.string().nullable(),
  ledger: z
    .object({
      checkedAt: instant,
      consistent: z.boolean(),
      systemFunding: money,
      customerLiabilities: money,
      currency: z.string(),
    })
    .nullable(),
});

export type ReconciliationSummary = z.infer<typeof summarySchema>;

export type Amounts = ReconciliationSummary['inconclusiveAmounts'];

export const reconciliationQuery = queryOptions({
  queryKey: ['reconciliation'],
  queryFn: ({ signal }) => get(summarySchema, '/api/v1/reconciliation/summary', { signal }),
});
