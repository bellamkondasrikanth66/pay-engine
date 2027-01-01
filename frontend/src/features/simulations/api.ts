import { get, post } from '@/api/client';
import { id, instant, money, pageOf } from '@/api/schemas';
import * as z from '@/lib/zod';

const PATH = '/api/v1/simulations';

const RUNS = '/api/v1/simulation-runs';

const executionType = z.enum(['LIVE', 'CONTROLLED_FAILURE', 'RECORDED']);

const category = z.enum([
  'PAYMENT_RELIABILITY',
  'CONCURRENCY',
  'FRAUD_DETECTION',
  'FAILURE_RECOVERY',
  'FINANCIAL_INTEGRITY',
]);

const runSummarySchema = z.object({
  id,
  scenarioId: z.string(),
  title: z.string(),
  executionType,
  status: z.string(),
  createdAt: instant,
  completedAt: instant.nullable(),
  durationMs: z.number().nullable(),
});

const simulationSchema = z.object({
  id: z.string(),
  title: z.string(),
  description: z.string(),
  category,
  concept: z.string(),
  executionType,
  services: z.array(z.string()),
  initialBalance: money.nullable(),
  amount: money.nullable(),
  requests: z.number(),
  payments: z.number(),
  expectedResults: z.array(z.string()),
  typicalDurationMs: z.number(),
  available: z.boolean(),
  unavailableReason: z.string().nullable(),
  hasRecording: z.boolean(),
  latestRun: runSummarySchema.nullable(),
});

const catalogSchema = z.object({
  simulations: z.array(simulationSchema),
  usedRuns: z.number(),
  maxRuns: z.number(),
  unfinishedRunId: id.nullable(),
});

const party = z.object({ accountId: id, name: z.string(), accountNumber: z.string() });

const evidenceSchema = z.object({
  source: party.nullable(),
  destination: party.nullable(),
  balances: z.array(z.object({ moment: z.string(), source: money, destination: money, observedAt: instant })),
  requests: z.array(
    z.object({
      number: z.number(),
      action: z.string(),
      httpStatus: z.number(),
      duplicate: z.boolean(),
      code: z.string().nullable(),
      durationMs: z.number(),
      sentAt: instant,
    }),
  ),
  payments: z.array(
    z.object({
      id,
      reference: z.string(),
      amount: money,
      status: z.string(),
      failureCode: z.string().nullable(),
      ledgerTransactionId: id.nullable(),
      createdAt: instant,
    }),
  ),
  ledgerTransactions: z.array(
    z.object({ id, type: z.string(), amount: money, reversalOf: id.nullable(), createdAt: instant }),
  ),
  expectations: z.array(
    z.object({
      title: z.string(),
      expected: z.string(),
      actual: z.string(),
      outcome: z.enum(['CONFIRMED', 'CONTRADICTED', 'NOT_VERIFIED']),
    }),
  ),
  notes: z.array(z.string()),
});

const runSchema = runSummarySchema.extend({
  // A recording is not a run of this workspace, so it has no ID.
  id: id.nullable(),
  waitingFor: z.string().nullable(),
  correlationId: z.string(),
  problem: z.object({ code: z.string(), message: z.string() }).nullable(),
  steps: z.array(
    z.object({
      title: z.string(),
      detail: z.string(),
      source: z.string(),
      occurredAt: instant,
      recordedAt: instant,
    }),
  ),
  evidence: evidenceSchema,
});

const recordingSchema = z
  .object({
    version: z.string(),
    commit: z.string(),
    capturedOn: z.iso.date(),
    environment: z.string(),
    run: runSchema,
  })
  // Nothing that calls itself live may ever appear as a recording.
  .refine(({ run }) => run.executionType === 'RECORDED' && run.id === null);

export type Simulation = z.infer<typeof simulationSchema>;
export type Catalog = z.infer<typeof catalogSchema>;
export type Category = z.infer<typeof category>;
export type ExecutionType = z.infer<typeof executionType>;
export type RunSummary = z.infer<typeof runSummarySchema>;
export type Run = z.infer<typeof runSchema>;
export type Evidence = Run['evidence'];
export type Recording = z.infer<typeof recordingSchema>;

export const getCatalog = (signal?: AbortSignal) => get(catalogSchema, PATH, { signal });

export const getRecording = (scenario: string, signal?: AbortSignal) =>
  get(recordingSchema, `${PATH}/${encodeURIComponent(scenario)}/recording`, { signal });

export const getRun = (run: string, signal?: AbortSignal) =>
  get(runSchema, `${RUNS}/${encodeURIComponent(run)}`, { signal });

export const searchRuns = (page: number, size: number, signal?: AbortSignal) =>
  get(pageOf(runSummarySchema), RUNS, { query: { page, size }, signal });

/** The scenario is all that a visitor can choose, so the body is empty. */
export const startRun = (scenario: string, idempotencyKey: string) =>
  post(runSchema, `${PATH}/${encodeURIComponent(scenario)}/runs`, { body: {}, idempotencyKey });
