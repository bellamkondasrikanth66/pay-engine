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

type Definition = Omit<Simulation, 'available' | 'unavailableReason' | 'hasRecording' | 'latestRun'>;

const PAYMENT_SERVICES = ['Payment Service', 'Account Service', 'Fraud Service', 'Ledger Service'];

function define(
  id: string,
  title: string,
  description: string,
  category: Category,
  concept: string,
  numbers: { balance: number | null; amount: number | null; requests: number; payments: number },
  expectedResults: string[],
  executionType: ExecutionType = 'LIVE',
): Definition {
  const money = (dollars: number | null) => (dollars === null ? null : `${dollars}.00`);
  return {
    id,
    title,
    description,
    category,
    concept,
    executionType,
    services: PAYMENT_SERVICES,
    initialBalance: money(numbers.balance),
    amount: money(numbers.amount),
    requests: numbers.requests,
    payments: numbers.payments,
    expectedResults,
    typicalDurationMs: executionType === 'LIVE' ? 1500 : 7000,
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
    ['One payment is stored', 'Exactly $100.00 moves'],
  ),
  define(
    'concurrent-payments',
    'Concurrent Payments',
    'Five payments of $100 start at the same moment, but the account holds only $250.',
    'CONCURRENCY',
    'Row-level locking in one database transaction',
    { balance: 250, amount: 100, requests: 5, payments: 5 },
    ['Two payments succeed', 'Three are rejected for insufficient funds'],
  ),
  define(
    'insufficient-balance',
    'Insufficient Balance',
    'A customer tries to send $500 from an account that holds $100.',
    'PAYMENT_RELIABILITY',
    'Atomic validation in the ledger',
    { balance: 100, amount: 500, requests: 1, payments: 1 },
    ['The ledger refuses it for insufficient funds', 'Both balances stay the same'],
  ),
  define(
    'high-value-payment',
    'High-Value Payment Review',
    'An unusually large payment of $6,000 has to be looked at before any money moves.',
    'FRAUD_DETECTION',
    'Risk-based screening',
    { balance: 8000, amount: 6000, requests: 1, payments: 1 },
    ['The payment is held, and not rejected'],
  ),
  define(
    'fraudulent-payment',
    'Fraudulent Payment Detection',
    'A payment of $10,000 reaches the limit at which the fraud rules decline every payment.',
    'FRAUD_DETECTION',
    'Rule-based fraud prevention',
    { balance: 12_000, amount: 10_000, requests: 1, payments: 1 },
    ['The fraud rules decline the payment'],
  ),
  define(
    'lost-response',
    'Lost Payment Response',
    'The ledger moves the money, but its answer never reaches the payment service.',
    'FAILURE_RECOVERY',
    'Recovery of ambiguous outcomes',
    ONE,
    ['Recovery finds the transfer by its reference', 'The ledger has exactly one transfer'],
    'CONTROLLED_FAILURE',
  ),
  define(
    'service-outage',
    'Service Outage Recovery',
    'The ledger cannot be reached for a moment while a payment is being processed.',
    'FAILURE_RECOVERY',
    'Retry with backoff and durable state',
    ONE,
    ['A retry is stored and scheduled', 'The ledger has exactly one transfer'],
    'CONTROLLED_FAILURE',
  ),
  define(
    'delayed-notification',
    'Delayed Notification',
    'A payment is complete at once, while the message about it arrives several seconds later.',
    'FAILURE_RECOVERY',
    'Transactional outbox and eventual consistency',
    ONE,
    ['The event is published later'],
    'CONTROLLED_FAILURE',
  ),
  define(
    'payment-refund',
    'Payment Reversal and Refund',
    'A completed payment of $200 is returned in full without deleting anything from its history.',
    'PAYMENT_RELIABILITY',
    'Compensating transactions',
    { balance: 500, amount: 200, requests: 4, payments: 1 },
    ['The refund posts one compensating reversal', 'Both balances are restored'],
  ),
  define(
    'financial-integrity',
    'Financial Integrity Check',
    'An independent check proves that payments, balances and ledger entries of your workspace agree.',
    'FINANCIAL_INTEGRITY',
    'Double-entry accounting and reconciliation',
    { balance: null, amount: null, requests: 0, payments: 0 },
    ['Debits equal credits', 'No customer balance is negative'],
  ),
];

/** How many payments go through, and how the others end. */
const ENDINGS: Record<string, { completed: number; status: string; code: string | null }> = {
  'concurrent-payments': { completed: 2, status: 'REJECTED', code: 'INSUFFICIENT_FUNDS' },
  'insufficient-balance': { completed: 0, status: 'REJECTED', code: 'INSUFFICIENT_FUNDS' },
  'high-value-payment': { completed: 0, status: 'FRAUD_REVIEW', code: 'FRAUD_REVIEW_REQUIRED' },
  'fraudulent-payment': { completed: 0, status: 'REJECTED', code: 'PAYMENT_DECLINED' },
};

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

const at = (milliseconds: number) => new Date(NOW.getTime() + milliseconds).toISOString();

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
      createdAt: at(0),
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
    run.evidence = observe(definition, final ? status : null);
    run.steps = narrate(definition, run.evidence, final);
    if (final) {
      run.durationMs = definition.typicalDurationMs - 88;
      run.completedAt = at(run.durationMs);
    }
    if (status === 'INCONCLUSIVE') {
      run.problem = {
        code: 'TIMED_OUT',
        message:
          'The result could not be confirmed in time. PayEngine still finishes every payment that has begun.',
      };
    }
  }
}

/** The evidence of a run, which is only complete if the run has ended. */
function observe(definition: Definition, result: string | null): Evidence {
  const { id, initialBalance, amount, requests, payments: count } = definition;
  const expectation = (title: string, expected: string, actual = expected) => ({
    title,
    expected,
    actual: result === 'INCONCLUSIVE' ? 'Not verified' : actual,
    outcome:
      result === 'INCONCLUSIVE'
        ? ('NOT_VERIFIED' as const)
        : expected === actual
          ? ('CONFIRMED' as const)
          : ('CONTRADICTED' as const),
  });
  if (initialBalance === null || amount === null) {
    const scope = ['Your workspace', 'Your simulations'];
    return {
      ...EMPTY,
      expectations: result
        ? scope.flatMap((name) => [
            expectation(`${name}: negative customer balances`, '0', result === 'FAILED' ? '1' : '0'),
            expectation(`${name}: postings without a payment or refund`, '0'),
          ])
        : [],
      notes: result ? ['Your workspace: 12 payments and 18 ledger transactions were examined.'] : [],
    };
  }

  const ending = ENDINGS[id] ?? { completed: 1, status: 'COMPLETED', code: null };
  const refunded = id === 'payment-refund';
  const moved = toCents(amount) * BigInt(ending.completed) * (result === 'FAILED' ? 2n : 1n);
  const balances = (moment: string, cents: bigint, after: number) => ({
    moment,
    source: fromCents(toCents(initialBalance) - cents),
    destination: fromCents(cents),
    observedAt: at(after),
  });
  const payments = Array.from({ length: count }, (_, index) => {
    const completed = index < ending.completed;
    return {
      id: uuid(21, index + 1),
      reference: `PAY-SIMULATION${index + 1}`,
      amount,
      status: completed ? (refunded && result ? 'REFUNDED' : 'COMPLETED') : ending.status,
      failureCode: completed ? null : ending.code,
      ledgerTransactionId: completed ? uuid(22, index + 1) : null,
      createdAt: at(420 + index),
    };
  });
  const transfers = payments.flatMap(({ ledgerTransactionId }, index) =>
    ledgerTransactionId === null
      ? []
      : [{ id: ledgerTransactionId, type: 'TRANSFER', amount, reversalOf: null, createdAt: at(510 + index) }],
  );
  const reversal = { id: uuid(23, 1), type: 'REVERSAL', amount, reversalOf: uuid(22, 1), createdAt: at(700) };
  const before = balances('Before', 0n, 300);
  return {
    source: { accountId: uuid(24, 1), name: 'Simulation Payer', accountNumber: 'PE102866482996' },
    destination: { accountId: uuid(24, 2), name: 'Simulation Receiver', accountNumber: 'PE590187398543' },
    balances: !result
      ? [before]
      : refunded
        ? [before, balances('After the payment', moved, 600), balances('After the refund', 0n, 900)]
        : [before, balances('After', moved, 900)],
    requests: Array.from({ length: requests }, (_, index) => {
      const duplicate = count === 1 && index > 0;
      return {
        number: index + 1,
        action: refunded && index > 0 ? 'Refund' : 'Payment',
        httpStatus: duplicate ? 200 : ending.completed > index ? 201 : 422,
        duplicate,
        code: ending.completed > index || duplicate ? null : ending.code,
        durationMs: 84 + index * 11,
        sentAt: at(400),
      };
    }),
    payments,
    ledgerTransactions: !result ? [] : refunded ? [...transfers, reversal] : transfers,
    expectations: result
      ? [
          expectation('Payments stored', String(count)),
          expectation(
            'Transfers in the ledger',
            String(ending.completed),
            String(result === 'FAILED' ? ending.completed + 1 : ending.completed),
          ),
        ]
      : [],
    notes: [],
  };
}

function narrate(definition: Definition, evidence: Evidence, final: boolean): Run['steps'] {
  const step = (title: string, detail: string, source: string, time: number) => ({
    title,
    detail,
    source,
    occurredAt: at(time),
    recordedAt: at(time + 20),
  });
  if (definition.amount === null) {
    return final ? [step('Your workspace: records compared', '18 transactions', 'Ledger Service', 500)] : [];
  }
  const steps = [
    step('Accounts opened', 'Two new accounts that only this simulation uses', 'Simulation Lab', 140),
    step('Balances recorded: before', 'From the ledger', 'Ledger Service', 300),
    step('Payment request sent', `$${definition.amount}`, 'Simulation Lab', 400),
  ];
  if (definition.executionType === 'CONTROLLED_FAILURE') {
    steps.push(
      step(
        'Outcome unknown, payment waits for proof',
        'The simulated loss of an answer',
        'Payment Service',
        520,
      ),
    );
  }
  if (final) {
    steps.push(
      ...evidence.ledgerTransactions.map(({ type }, index) =>
        step(
          type === 'TRANSFER' ? 'Ledger committed the transfer' : 'Ledger committed the reversal',
          'With one debit and one credit entry',
          'Ledger Service',
          600 + index,
        ),
      ),
      step('Balances recorded: after', 'From the ledger', 'Ledger Service', 900),
    );
  }
  return steps;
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
