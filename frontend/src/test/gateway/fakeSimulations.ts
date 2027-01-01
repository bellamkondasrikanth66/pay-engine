import type {
  Category,
  Evidence,
  ExecutionType,
  Recording,
  Run,
  Simulation,
} from '@/features/simulations/api';
import { fromCents, toCents } from '@/lib/money';

import { NOW, uuid } from './data';
import type { Answer, FakeRequest, FakeResponse } from './fakeGateway';
import concurrentPayments from './runs/concurrent-payments.json' with { type: 'json' };
import delayedNotification from './runs/delayed-notification.json' with { type: 'json' };
import duplicatePayment from './runs/duplicate-payment.json' with { type: 'json' };
import financialIntegrity from './runs/financial-integrity.json' with { type: 'json' };
import fraudulentPayment from './runs/fraudulent-payment.json' with { type: 'json' };
import highValuePayment from './runs/high-value-payment.json' with { type: 'json' };
import insufficientBalance from './runs/insufficient-balance.json' with { type: 'json' };
import lostResponse from './runs/lost-response.json' with { type: 'json' };
import paymentRefund from './runs/payment-refund.json' with { type: 'json' };
import serviceOutage from './runs/service-outage.json' with { type: 'json' };

/** What the real services have answered in a test environment. Only the time is moved, see {@link move}. */
const CAPTURED: Record<string, unknown> = {
  'duplicate-payment': duplicatePayment,
  'concurrent-payments': concurrentPayments,
  'insufficient-balance': insufficientBalance,
  'high-value-payment': highValuePayment,
  'fraudulent-payment': fraudulentPayment,
  'lost-response': lostResponse,
  'service-outage': serviceOutage,
  'delayed-notification': delayedNotification,
  'payment-refund': paymentRefund,
  'financial-integrity': financialIntegrity,
};

type Captured = Pick<Run, 'createdAt' | 'completedAt' | 'durationMs' | 'steps' | 'evidence'>;

type Definition = Omit<Simulation, 'available' | 'unavailableReason' | 'hasRecording' | 'latestRun'>;

const PAYMENT_SERVICES = ['Payment Service', 'Account Service', 'Fraud Service', 'Ledger Service'];

const RECOVERY_SERVICES = ['Payment Service', 'Ledger Service'];

function define(
  id: string,
  title: string,
  description: string,
  category: Category,
  concept: string,
  numbers: { balance: number | null; amount: number | null; requests: number; payments: number },
  expectedResults: string[],
  executionType: ExecutionType = 'LIVE',
  services = PAYMENT_SERVICES,
): Definition {
  const money = (dollars: number | null) => (dollars === null ? null : `${dollars}.00`);
  return {
    id,
    title,
    description,
    category,
    concept,
    executionType,
    services,
    initialBalance: money(numbers.balance),
    amount: money(numbers.amount),
    requests: numbers.requests,
    payments: numbers.payments,
    expectedResults,
    typicalDurationMs: executionType === 'LIVE' ? 700 : 5300,
  };
}

const ONE = { balance: 500, amount: 100, requests: 1, payments: 1 };

const DEFINITIONS: Definition[] = [
  define(
    'duplicate-payment',
    'Duplicate Payment',
    'A customer clicks Pay five times because the first request seems slow. Only one payment may happen.',
    'PAYMENT_RELIABILITY',
    'Durable idempotency',
    { ...ONE, requests: 5 },
    [
      'Five identical requests are answered',
      'One payment is stored',
      'One ledger transfer is posted',
      'Four requests are recognized as duplicates',
      'Exactly $100.00 moves',
    ],
  ),
  define(
    'concurrent-payments',
    'Concurrent Payments',
    'Five payments of $100 start at the same moment, but the account holds only $250.',
    'CONCURRENCY',
    'Row-level locking in one database transaction',
    { balance: 250, amount: 100, requests: 5, payments: 5 },
    [
      'Five different payments are attempted',
      'Two payments succeed',
      'Three are rejected for insufficient funds',
      'The paying account keeps $50.00',
      'No balance becomes negative',
    ],
  ),
  define(
    'insufficient-balance',
    'Insufficient Balance',
    'A customer tries to send $500 from an account that holds $100.',
    'PAYMENT_RELIABILITY',
    'Atomic validation in the ledger',
    { balance: 100, amount: 500, requests: 1, payments: 1 },
    [
      'The payment passes the account and fraud checks',
      'The ledger refuses it for insufficient funds',
      'No transfer is posted',
      'Both balances stay the same',
    ],
  ),
  define(
    'high-value-payment',
    'High-Value Payment Review',
    'An unusually large payment of $6,000 has to be looked at before any money moves.',
    'FRAUD_DETECTION',
    'Risk-based screening',
    { balance: 8000, amount: 6000, requests: 1, payments: 1 },
    [
      'The fraud rules ask for a review',
      'The payment is held, and not rejected',
      'No transfer is posted',
      'Both balances stay the same',
    ],
  ),
  define(
    'fraudulent-payment',
    'Fraudulent Payment Detection',
    'A payment of $10,000 reaches the limit at which the fraud rules decline every payment.',
    'FRAUD_DETECTION',
    'Rule-based fraud prevention',
    { balance: 12_000, amount: 10_000, requests: 1, payments: 1 },
    [
      'The account has enough money',
      'The fraud rules decline the payment',
      'The ledger never receives a request',
      'Both balances stay the same',
    ],
  ),
  define(
    'lost-response',
    'Lost Payment Response',
    'The ledger moves the money, but its answer never reaches the payment service.',
    'FAILURE_RECOVERY',
    'Recovery of ambiguous outcomes',
    ONE,
    [
      'The payment waits for proof, and is not repeated blindly',
      'Recovery finds the transfer by its reference',
      'The payment is completed',
      'The ledger has exactly one transfer',
    ],
    'CONTROLLED_FAILURE',
    RECOVERY_SERVICES,
  ),
  define(
    'service-outage',
    'Service Outage Recovery',
    'The ledger cannot be reached for a moment while a payment is being processed.',
    'FAILURE_RECOVERY',
    'Retry with backoff and durable state',
    ONE,
    [
      'The payment is not called completed during the outage',
      'A retry is stored and scheduled',
      'The retry completes the payment',
      'The ledger has exactly one transfer',
    ],
    'CONTROLLED_FAILURE',
    RECOVERY_SERVICES,
  ),
  define(
    'delayed-notification',
    'Delayed Notification',
    'A payment is complete at once, while the message about it arrives several seconds later.',
    'FAILURE_RECOVERY',
    'Transactional outbox and eventual consistency',
    ONE,
    [
      'The payment completes without waiting',
      'The event is stored together with the payment',
      'The event is published later',
      'Each account gets exactly one notification',
    ],
    'CONTROLLED_FAILURE',
    ['Payment Service', 'Ledger Service', 'Kafka', 'Notification Service'],
  ),
  define(
    'payment-refund',
    'Payment Reversal and Refund',
    'A completed payment of $200 is returned in full without deleting anything from its history.',
    'PAYMENT_RELIABILITY',
    'Compensating transactions',
    { balance: 500, amount: 200, requests: 4, payments: 1 },
    [
      'The payment moves $200.00',
      'The refund posts one compensating reversal',
      'The original transfer stays in the ledger',
      'A repeated refund has no second effect',
      'Both balances are restored',
    ],
  ),
  define(
    'financial-integrity',
    'Financial Integrity Check',
    'An independent check proves that payments, balances and ledger entries of your workspace agree.',
    'FINANCIAL_INTEGRITY',
    'Double-entry accounting and reconciliation',
    { balance: null, amount: null, requests: 0, payments: 0 },
    [
      'Debits equal credits',
      'Every balance matches its ledger entries',
      'No customer balance is negative',
      'Every completed payment and refund has its posting',
      'Held and rejected payments have none',
    ],
    'LIVE',
    ['Ledger Service', 'Payment Service', 'Reconciliation Service'],
  ),
];

const EMPTY: Evidence = {
  source: null,
  destination: null,
  balances: [],
  requests: [],
  payments: [],
  ledgerTransactions: [],
  expectations: [],
  notes: [],
};

type StoredRun = { run: Run; key: string | null };

/** The simulations of the account service. A run makes progress whenever somebody asks for it. */
export class FakeSimulations {
  /** Newest first */
  readonly runs: StoredRun[] = [];
  readonly maxRuns = 20;
  usedRuns = 0;
  /** How the next runs end. An unfinished status lets them stay there. */
  result = 'PASSED';
  /** Changes what the service says about a scenario. */
  readonly changes: Record<string, Partial<Simulation>> = {};

  /** A run that has already ended. */
  add(scenario: string, status = 'PASSED'): Run {
    const run = this.create(scenario, null);
    this.advance(run, status);
    return run;
  }

  handle({ method, path, query, headers }: FakeRequest): Answer | null {
    const [, collection, name = '', action = ''] =
      /^\/api\/v1\/(simulations|simulation-runs)(?:\/([^/]+))?(?:\/([^/]+))?$/.exec(path) ?? [];
    const route = `${method} ${collection}${name && '/:name'}${action && `/${action}`}`;
    switch (route) {
      case 'GET simulations':
        return ok({
          simulations: DEFINITIONS.map((definition) => this.describe(definition)),
          usedRuns: this.usedRuns,
          maxRuns: this.maxRuns,
          unfinishedRunId: this.unfinished()?.id ?? null,
        });
      case 'GET simulations/:name/recording':
        return this.describe(find(name)).hasRecording ? ok(record(this.add(name))) : missing();
      case 'POST simulations/:name/runs':
        return this.start(name, headers['Idempotency-Key'] ?? headers['idempotency-key'] ?? '');
      case 'GET simulation-runs': {
        const page = Number(query.get('page') ?? 0);
        const size = Number(query.get('size') ?? 10);
        return ok({
          content: this.runs.slice(page * size, (page + 1) * size).map(({ run }) => summarize(run)),
          page,
          size,
          totalElements: this.runs.length,
          totalPages: Math.ceil(this.runs.length / size),
        });
      }
      case 'GET simulation-runs/:name': {
        const run = this.runs.find((stored) => stored.run.id === name)?.run;
        if (!run) {
          return missing();
        }
        const answer = ok(structuredClone(run));
        if (run.completedAt === null) {
          this.advance(run, run.status === 'CREATED' ? 'RUNNING' : this.result);
        }
        return answer;
      }
      default:
        return null;
    }
  }

  private start(scenario: string, key: string): FakeResponse {
    const earlier = this.runs.find((stored) => stored.key === key)?.run;
    if (earlier) {
      return { status: 200, body: structuredClone(earlier), headers: { 'Idempotent-Replayed': 'true' } };
    }
    if (this.unfinished()) {
      return refuse(409, 'SIMULATION_RUNNING', 'Another simulation is still running in this workspace.');
    }
    if (this.usedRuns >= this.maxRuns) {
      return refuse(409, 'DEMO_LIMIT_REACHED', 'This workspace has reached its limit of 20 simulations.');
    }
    return { status: 202, body: structuredClone(this.create(scenario, key)) };
  }

  private unfinished(): Run | undefined {
    return this.runs.find(({ run }) => run.completedAt === null)?.run;
  }

  private describe(definition: Definition): Simulation {
    const latest = this.runs.find(({ run }) => run.scenarioId === definition.id && run.completedAt !== null);
    return {
      ...definition,
      available: true,
      unavailableReason: null,
      hasRecording: definition.executionType === 'CONTROLLED_FAILURE',
      latestRun: latest ? summarize(latest.run) : null,
      ...this.changes[definition.id],
    };
  }

  private create(scenario: string, key: string | null): Run {
    const { title, executionType } = find(scenario);
    this.usedRuns += 1;
    const id = uuid(20, this.usedRuns);
    const run: Run = {
      id,
      scenarioId: scenario,
      title,
      executionType,
      status: 'CREATED',
      waitingFor: null,
      correlationId: id,
      createdAt: NOW.toISOString(),
      completedAt: null,
      durationMs: null,
      problem: null,
      steps: [],
      evidence: EMPTY,
    };
    this.runs.unshift({ run, key });
    return run;
  }

  private advance(run: Run, status: string) {
    const definition = find(run.scenarioId);
    const final = ['PASSED', 'FAILED', 'INCONCLUSIVE'].includes(status);
    run.status = status;
    run.waitingFor = status === 'PENDING_RECOVERY' ? 'the payment service to finish the payment' : null;
    const captured = move(CAPTURED[run.scenarioId] as Captured, run.createdAt);
    const known = final && status !== 'INCONCLUSIVE' ? captured : cut(captured, status);
    run.steps = known.steps;
    run.evidence = known.evidence;
    if (status === 'FAILED') {
      Object.assign(run, contradict(known, definition.amount));
    }
    if (final) {
      run.durationMs = captured.durationMs;
      run.completedAt = captured.completedAt;
    }
    if (status === 'INCONCLUSIVE') {
      const expectations = captured.evidence.expectations.map((expectation) => ({
        ...expectation,
        actual: 'Not verified',
        outcome: 'NOT_VERIFIED' as const,
      }));
      run.evidence = { ...run.evidence, expectations };
      run.problem = {
        code: 'TIMED_OUT',
        message:
          'The result could not be confirmed in time. PayEngine still finishes every payment that has begun.',
      };
    }
  }
}

/** As if the captured run had started at another time. All distances between its times stay the same. */
function move(captured: Captured, start: string): Captured {
  const distance = Date.parse(start) - Date.parse(captured.createdAt);
  const text = JSON.stringify(captured).replace(/"\d{4}-\d\d-\d\dT[^"]+Z"/g, (time) =>
    JSON.stringify(new Date(Date.parse(JSON.parse(time) as string) + distance).toISOString()),
  );
  return JSON.parse(text) as Captured;
}

/** The last step that is known while a run waits, and what the payment service says about the payment. */
const WAITING: Record<string, string> = {
  'Outcome unknown, payment waits for proof': 'PENDING_CONFIRMATION',
  'Retry scheduled': 'RETRY_SCHEDULED',
  'Notifications checked': 'COMPLETED',
};

/** What is known about a run that has not ended. The ledger is only read at the end. */
function cut({ steps, evidence, ...times }: Captured, status: string): Captured {
  const waits = ['PENDING_RECOVERY', 'INCONCLUSIVE'].includes(status);
  const waiting = waits ? steps.findIndex(({ title }) => title in WAITING) : -1;
  const sent = steps.findIndex(({ title }) => /payment requests? sent|^Scope fixed/i.test(title));
  const known =
    status === 'CREATED' || status === 'PREPARING' ? [] : steps.slice(0, Math.max(waiting, sent) + 1);
  const last = known.at(-1);
  const isKnown = (title: string) => known.some((step) => step.title === title);
  return {
    ...times,
    steps: known,
    evidence: {
      ...EMPTY,
      source: last ? evidence.source : null,
      destination: last ? evidence.destination : null,
      balances: evidence.balances.filter(({ moment }) =>
        isKnown(`Balances recorded: ${moment.toLowerCase()}`),
      ),
      requests: waiting < 0 ? [] : evidence.requests,
      payments:
        waiting < 0 || !last
          ? []
          : evidence.payments.map((payment) => {
              const now = WAITING[last.title] ?? payment.status;
              const transaction = now === 'COMPLETED' ? payment.ledgerTransactionId : null;
              return { ...payment, status: now, ledgerTransactionId: transaction };
            }),
    },
  };
}

/** Evidence of a mistake that PayEngine must never make: the money has moved once more than it should. */
function contradict({ steps, evidence }: Captured, amount: string | null): Pick<Run, 'steps' | 'evidence'> {
  const wrong =
    amount === null ? 0 : evidence.expectations.findIndex(({ title }) => /^Transfers/.test(title));
  const expectations = evidence.expectations.map((expectation, index) =>
    index === wrong
      ? {
          ...expectation,
          actual: String(Number(expectation.expected) + 1),
          outcome: 'CONTRADICTED' as const,
        }
      : expectation,
  );
  if (amount === null) {
    return { steps, evidence: { ...evidence, expectations } };
  }
  const move = (balance: string, cents: bigint) => fromCents(toCents(balance) + cents);
  const balances = evidence.balances.map((balance, index) =>
    index === 0
      ? balance
      : {
          ...balance,
          source: move(balance.source, -toCents(amount)),
          destination: move(balance.destination, toCents(amount)),
        },
  );
  const createdAt = evidence.balances.at(-1)?.observedAt ?? NOW.toISOString();
  const second = { id: uuid(22, 99), type: 'TRANSFER', amount, reversalOf: null, createdAt };
  const ledgerTransactions = [...evidence.ledgerTransactions, second];
  const step = {
    title: 'Ledger committed the transfer',
    detail: `$${amount}, with one debit and one credit entry`,
    source: 'Ledger Service',
    occurredAt: createdAt,
    recordedAt: createdAt,
  };
  return { steps: [...steps, step], evidence: { ...evidence, expectations, balances, ledgerTransactions } };
}

function record(run: Run): Recording {
  return {
    version: '0.1.0',
    commit: 'abc1234',
    capturedOn: '2026-12-29',
    environment: 'Isolated test environment',
    run: { ...run, id: null, executionType: 'RECORDED', createdAt: '2026-12-29T18:00:00Z' },
  };
}

function find(scenario: string): Definition {
  const definition = DEFINITIONS.find(({ id }) => id === scenario);
  if (!definition) {
    throw new Error(`Unknown scenario ${scenario}`);
  }
  return definition;
}

function summarize({
  id,
  scenarioId,
  title,
  executionType,
  status,
  createdAt,
  completedAt,
  durationMs,
}: Run) {
  return {
    id: id ?? '',
    scenarioId,
    title,
    executionType,
    status,
    createdAt,
    completedAt,
    durationMs,
  };
}

const ok = (body: unknown): FakeResponse => ({ status: 200, body });

const refuse = (status: number, code: string, detail: string): FakeResponse => ({
  status,
  body: { title: code, status, detail, code },
});

const missing = () => refuse(404, 'NOT_FOUND', 'The resource does not exist.');
