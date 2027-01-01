import type { Account } from '@/features/accounts/api';
import type { FraudAlert, FraudSummary } from '@/features/fraud/api';
import type { LedgerEntry, LedgerTransaction } from '@/features/ledger/api';
import type { Notification } from '@/features/notifications/api';
import type { Payment, Refund, TimelineEntry } from '@/features/payments/api';
import type { ReconciliationSummary } from '@/features/reconciliation/api';
import { addDays } from '@/lib/dates';
import { formatMoney, fromCents, sumMoney, toCents } from '@/lib/money';

import {
  createAccounts,
  createHistory,
  createPayments,
  createRefunds,
  type FakeAccount,
  NOW,
  uuid,
} from './data';
import { FakeSessions } from './fakeSessions';
import { FakeSimulations } from './fakeSimulations';

export type FakeRequest = {
  method: string;
  path: string;
  query: URLSearchParams;
  headers: Record<string, string>;
  body: Record<string, string>;
};

export type FakeResponse = { status: number; body?: unknown; headers?: Record<string, string> };

/** What a test can answer. "no-answer" means that the connection breaks. */
export type Answer = FakeResponse | 'no-answer';

type Handler = (request: FakeRequest) => Answer | Promise<Answer>;

type Route = { method: string; pattern: RegExp; handler: Handler };

const SETTLED = ['COMPLETED', 'REFUND_PENDING', 'REFUNDED'];

const amountOf = (value: unknown) => fromCents(toCents(String(value)));

export const problem = (
  status: number,
  code: string,
  detail: string,
  extra: Record<string, unknown> = {},
): FakeResponse => ({
  status,
  body: { type: 'about:blank', title: code, status, detail, code, correlationId: uuid(9, 7), ...extra },
});

/**
 * Behaves like the gateway and the services behind it, for tests that must not need them. It holds
 * everything in memory and follows the documented contracts, including idempotency.
 */
export class FakeGateway {
  readonly requests: FakeRequest[] = [];
  readonly sessions = new FakeSessions();
  readonly simulations = new FakeSimulations();
  readonly accounts;
  readonly customers;
  payments: Payment[] = createPayments();
  refunds: Refund[] = createRefunds(this.payments);
  notifications: Notification[] = this.payments.slice(0, 45).map(toNotification);
  reconciliation: ReconciliationSummary = RECONCILIATION;
  /** Whether the services open wallets for new accounts, which is a moment after the account. */
  opensWallets = true;
  private readonly withoutWallet = new Set<string>();
  private readonly overrides: Route[] = [];
  private readonly answers = new Map<string, { request: string; body: unknown }>();
  private created = 0;

  constructor() {
    const { accounts, customers } = createAccounts();
    this.accounts = accounts;
    this.customers = customers;
  }

  /** Replaces one endpoint. The latest replacement counts. */
  on(method: string, path: string, handler: Handler): this {
    this.overrides.unshift({ method, pattern: toPattern(path), handler });
    return this;
  }

  /** Makes an endpoint answer the normal way again. */
  restore(): this {
    this.overrides.length = 0;
    return this;
  }

  /** The requests to an endpoint that have arrived so far. */
  received(method: string, path: string): FakeRequest[] {
    const pattern = toPattern(path);
    return this.requests.filter((request) => request.method === method && pattern.test(request.path));
  }

  async handle(request: FakeRequest): Promise<Answer> {
    this.requests.push(request);
    const refusal = request.path.startsWith('/api/') ? this.sessions.refuse(request) : null;
    if (refusal) {
      return problem(refusal.status, refusal.code, refusal.detail);
    }
    const matches = (route: Route) => route.method === request.method && route.pattern.test(request.path);
    const route = this.overrides.find(matches) ?? this.routes.find(matches);
    if (route) {
      return route.handler(request);
    }
    return (
      this.sessions.handle(request) ??
      this.simulations.handle(request) ??
      problem(404, 'NOT_FOUND', 'There is no such endpoint.')
    );
  }

  private readonly routes: Route[] = [
    this.route('GET', '/api/v1/accounts', (request) => this.searchAccounts(request)),
    this.route('POST', '/api/v1/accounts', (request) => this.createAccount(request)),
    this.route('GET', '/api/v1/accounts/:id', ({ path }) =>
      found(
        this.accounts.map(withoutCents).find(({ id }) => path.endsWith(id)),
        'ACCOUNT_NOT_FOUND',
      ),
    ),
    this.route('POST', '/api/v1/customers', (request) => this.createCustomer(request)),
    this.route('GET', '/api/v1/customers/:id', ({ path }) =>
      found(
        this.customers.find(({ id }) => path.endsWith(id)),
        'CUSTOMER_NOT_FOUND',
      ),
    ),
    this.route('GET', '/api/v1/ledger/balances', ({ query }) => {
      const body = this.accounts
        .filter(({ id, cents }) => cents !== null && query.getAll('accountId').includes(id))
        .map(({ id, cents }) => ({
          accountId: id,
          balance: fromCents(cents ?? 0n),
          currency: 'USD',
          updatedAt: NOW.toISOString(),
        }));
      this.openWallets();
      return { status: 200, body };
    }),
    this.route('GET', '/api/v1/ledger/accounts/:id/entries', (request) => this.searchEntries(request)),
    this.route('GET', '/api/v1/ledger/transactions/:id', ({ path }) => this.getTransaction(last(path))),
    this.route('GET', '/api/v1/payments', (request) => this.searchPayments(request)),
    this.route('POST', '/api/v1/payments', (request) => this.createPayment(request)),
    this.route('GET', '/api/v1/payments/summary', ({ query }) => ({
      status: 200,
      body: summarize(this.paymentsBetween(query)),
    })),
    this.route('GET', '/api/v1/payments/timeline', ({ query }) => ({
      status: 200,
      body: this.divide(query),
    })),
    this.route('GET', '/api/v1/payments/:id', ({ path }) =>
      found(
        this.payments.find(({ id }) => id === last(path)),
        'PAYMENT_NOT_FOUND',
      ),
    ),
    this.route('GET', '/api/v1/payments/:id/history', ({ path }) => {
      const payment = this.payments.find(({ id }) => path.includes(id));
      return found(payment && createHistory(payment), 'PAYMENT_NOT_FOUND');
    }),
    this.route('GET', '/api/v1/payments/:id/refunds', ({ path }) => ({
      status: 200,
      body: this.refunds.filter(({ paymentId }) => path.includes(paymentId)),
    })),
    this.route('POST', '/api/v1/payments/:id/refund', (request) => this.createRefund(request)),
    this.route('GET', '/api/v1/fraud/summary', ({ query }) => ({
      status: 200,
      body: summarizeFraud(this.paymentsBetween(query)),
    })),
    this.route('GET', '/api/v1/fraud/alerts', ({ query }) => {
      const wanted = { REVIEW: 'MEDIUM', BLOCK: 'HIGH' }[query.get('decision') ?? ''];
      const alerts = this.paymentsBetween(query)
        .filter(({ status }) => status === 'FRAUD_REVIEW' || status === 'REJECTED')
        .map(toAlert)
        .filter(({ severity }) => !wanted || severity === wanted);
      return { status: 200, body: page(alerts, query) };
    }),
    this.route('GET', '/api/v1/reconciliation/summary', () => ({ status: 200, body: this.reconciliation })),
    this.route('GET', '/api/v1/notifications', ({ query }) => {
      const read = query.get('read');
      const chosen = this.notifications.filter(
        ({ readAt }) => !read || (readAt !== null) === (read === 'true'),
      );
      return { status: 200, body: page(chosen, query) };
    }),
    this.route('GET', '/api/v1/notifications/summary', () => {
      const unread = this.notifications.filter(({ readAt }) => readAt === null).length;
      const total = this.notifications.length;
      return { status: 200, body: { total, unread, read: total - unread, byType: {} } };
    }),
    this.route('PATCH', '/api/v1/notifications/:id/read', ({ path }) => {
      const notification = this.notifications.find(({ id }) => path.includes(id));
      if (notification) {
        Object.assign(notification, { status: 'READ', readAt: NOW.toISOString() });
      }
      return found(notification, 'NOTIFICATION_NOT_FOUND');
    }),
  ];

  private route(method: string, path: string, handler: Handler): Route {
    return { method, pattern: toPattern(path), handler };
  }

  private searchAccounts({ query }: FakeRequest): FakeResponse {
    const ids = query.getAll('id');
    const search = (query.get('search') ?? '').toLowerCase();
    const matching = this.accounts.filter(
      (account) =>
        (ids.length === 0 || ids.includes(account.id)) &&
        (account.customerName.toLowerCase().includes(search) ||
          account.accountNumber.toLowerCase().startsWith(search)) &&
        account.status === (query.get('status') ?? account.status) &&
        account.accountType === (query.get('accountType') ?? account.accountType),
    );
    return { status: 200, body: page(matching.map(withoutCents), query) };
  }

  private createCustomer({ body }: FakeRequest): FakeResponse {
    if (this.customers.some(({ email }) => email === body.email)) {
      return problem(409, 'DUPLICATE_EMAIL', 'A customer with this email address already exists.');
    }
    const { firstName = '', lastName = '', email = '' } = body;
    const id = uuid(2, 1000 + this.customers.length);
    const customer = { id, firstName, lastName, email, createdAt: NOW.toISOString() };
    this.customers.push(customer);
    return { status: 201, body: customer };
  }

  private createAccount({ body }: FakeRequest): FakeResponse {
    const customer = this.customers.find(({ id }) => id === body.customerId);
    if (!customer) {
      return problem(404, 'CUSTOMER_NOT_FOUND', 'The customer does not exist.');
    }
    const account = {
      id: uuid(1, 1000 + this.accounts.length),
      accountNumber: `PE${String(90_000_000_000 + this.accounts.length).padStart(12, '0')}`,
      customerId: customer.id,
      customerName: `${customer.firstName} ${customer.lastName}`,
      accountType: body.accountType ?? 'CHECKING',
      currency: 'USD',
      status: 'ACTIVE',
      createdAt: NOW.toISOString(),
      updatedAt: NOW.toISOString(),
      cents: null,
    };
    this.accounts.unshift(account);
    this.withoutWallet.add(account.id);
    return { status: 201, body: withoutCents(account) };
  }

  private openWallets() {
    if (this.opensWallets) {
      this.accounts
        .filter(({ id }) => this.withoutWallet.delete(id))
        .forEach((account) => (account.cents = 0n));
    }
  }

  private paymentsBetween(query: URLSearchParams): Payment[] {
    const from = Date.parse(query.get('from') ?? '2000-01-01T00:00:00Z');
    const to = Date.parse(query.get('to') ?? '2100-01-01T00:00:00Z');
    return this.payments.filter(({ createdAt }) => {
      const time = Date.parse(createdAt);
      return time >= from && time < to;
    });
  }

  private searchPayments({ query }: FakeRequest): FakeResponse {
    const statuses = query.getAll('status');
    const accounts = query.getAll('accountId');
    const min = toCents(query.get('minAmount') ?? '0');
    const max = toCents(query.get('maxAmount') ?? '99999999999');
    const matching = this.paymentsBetween(query).filter(
      (payment) =>
        (statuses.length === 0 || statuses.includes(payment.status)) &&
        (accounts.length === 0 ||
          accounts.includes(payment.sourceAccountId) ||
          accounts.includes(payment.destinationAccountId)) &&
        payment.paymentReference === (query.get('reference') ?? payment.paymentReference) &&
        toCents(payment.amount) >= min &&
        toCents(payment.amount) <= max,
    );
    return { status: 200, body: page(matching, query) };
  }

  private createPayment({ headers, body }: FakeRequest): FakeResponse {
    const key = headers['idempotency-key'] ?? '';
    const earlier = this.answers.get(key);
    if (earlier) {
      return earlier.request === JSON.stringify(body)
        ? { status: 200, body: earlier.body, headers: { 'Idempotent-Replayed': 'true' } }
        : problem(409, 'IDEMPOTENCY_CONFLICT', 'The key was used for a different request.');
    }
    const amount = amountOf(body.amount);
    const cents = toCents(amount);
    const source = this.accounts.find(({ id }) => id === body.sourceAccountId);
    const destination = this.accounts.find(({ id }) => id === body.destinationAccountId);
    if (!source || !destination) {
      return problem(400, 'VALIDATION_FAILED', 'The request is not valid.', {
        errors: [{ field: 'sourceAccountId', message: 'is unknown' }],
      });
    }
    const now = new Date(NOW.getTime() + ++this.created * 1000).toISOString();
    const refusal =
      cents >= 1_000_000n
        ? { code: 'PAYMENT_DECLINED', text: 'The payment was declined.' }
        : cents > (source.cents ?? 0n)
          ? { code: 'INSUFFICIENT_FUNDS', text: 'The account does not have enough money.' }
          : null;
    const status = refusal ? 'REJECTED' : cents >= 500_000n ? 'FRAUD_REVIEW' : 'COMPLETED';
    const payment: Payment = {
      id: uuid(3, 90_000 + this.created),
      paymentReference: `PAY-NEW${String(this.created).padStart(9, '0')}`,
      sourceAccountId: source.id,
      destinationAccountId: destination.id,
      amount,
      currency: 'USD',
      description: body.description ?? null,
      status,
      failureCode: refusal?.code ?? null,
      failureReason: refusal?.text ?? null,
      createdAt: now,
      updatedAt: now,
      completedAt: status === 'COMPLETED' ? now : null,
    };
    if (status === 'COMPLETED') {
      source.cents = (source.cents ?? 0n) - cents;
      destination.cents = (destination.cents ?? 0n) + cents;
    }
    this.payments.unshift(payment);
    this.notifications.unshift({
      ...toNotification(payment, 0),
      id: uuid(5, 90_000 + this.created),
      readAt: null,
    });
    this.answers.set(key, { request: JSON.stringify(body), body: payment });
    return refusal
      ? problem(422, refusal.code, refusal.text, { payment })
      : { status: status === 'COMPLETED' ? 201 : 202, body: payment };
  }

  private createRefund({ path, headers, body }: FakeRequest): FakeResponse {
    const key = headers['idempotency-key'] ?? '';
    const earlier = this.answers.get(key);
    if (earlier) {
      return { status: 200, body: earlier.body, headers: { 'Idempotent-Replayed': 'true' } };
    }
    const payment = this.payments.find(({ id }) => path.includes(id));
    if (!payment) {
      return problem(404, 'PAYMENT_NOT_FOUND', 'The payment does not exist.');
    }
    if (payment.status !== 'COMPLETED') {
      return problem(409, 'ALREADY_REFUNDED', 'The payment was already refunded.');
    }
    const cents = toCents(payment.amount);
    const recipient = this.accounts.find(({ id }) => id === payment.destinationAccountId);
    const payer = this.accounts.find(({ id }) => id === payment.sourceAccountId);
    const rejected = !recipient || !payer || (recipient.cents ?? 0n) < cents;
    const now = new Date(NOW.getTime() + ++this.created * 1000).toISOString();
    const refund: Refund = {
      id: uuid(4, 90_000 + this.created),
      refundReference: `REF-NEW${String(this.created).padStart(9, '0')}`,
      paymentId: payment.id,
      amount: payment.amount,
      currency: 'USD',
      reason: body.reason ?? '',
      status: rejected ? 'REJECTED' : 'COMPLETED',
      failureCode: rejected ? 'INSUFFICIENT_FUNDS' : null,
      failureReason: rejected ? 'The recipient does not have enough money for the refund.' : null,
      createdAt: now,
      updatedAt: now,
      completedAt: rejected ? null : now,
    };
    this.refunds.unshift(refund);
    this.answers.set(key, { request: JSON.stringify(body), body: refund });
    if (rejected) {
      return problem(422, 'INSUFFICIENT_FUNDS', refund.failureReason ?? '', { refund });
    }
    recipient.cents = (recipient.cents ?? 0n) - cents;
    payer.cents = (payer.cents ?? 0n) + cents;
    this.payments = this.payments.map((other) =>
      other === payment ? { ...payment, status: 'REFUNDED', updatedAt: now } : other,
    );
    return { status: 201, body: refund };
  }

  private divide(query: URLSearchParams): TimelineEntry[] {
    const end = Date.parse(query.get('to') ?? '');
    const byDay = query.get('interval') === 'DAY';
    const entries: TimelineEntry[] = [];
    let start = new Date(query.get('from') ?? '');
    while (start.getTime() < end) {
      const next = byDay ? addDays(start, 1) : new Date(start.getTime() + 3_600_000);
      const period = new URLSearchParams({ from: start.toISOString(), to: next.toISOString() });
      const summary = summarize(this.paymentsBetween(period));
      entries.push({
        start: start.toISOString(),
        totalPayments: summary.totalPayments,
        reviewPayments: summary.fraudReviewPayments + summary.manualReviewPayments,
        processedAmount: summary.totalProcessedAmount,
        refundedAmount: summary.totalRefundedAmount,
        netAmount: summary.netProcessedAmount,
      });
      start = next;
    }
    return entries;
  }

  private transactions(): LedgerTransaction[] {
    return this.payments.filter(({ status }) => SETTLED.includes(status)).flatMap(toTransactions);
  }

  private searchEntries({ path, query }: FakeRequest): FakeResponse {
    const accountId = path.split('/').at(-2) ?? '';
    if (this.accounts.find(({ id }) => id === accountId)?.cents === null) {
      return problem(404, 'LEDGER_ACCOUNT_NOT_FOUND', 'The account has no wallet.');
    }
    const entries = this.transactions().flatMap((transaction) =>
      transaction.entries
        .filter((entry) => entry.accountId === accountId)
        .map((entry): LedgerEntry => ({
          id: transaction.id.replace(/^\d{8}/, entry.entryType === 'DEBIT' ? '00000071' : '00000072'),
          transactionId: transaction.id,
          referenceId: transaction.referenceId,
          transactionType: transaction.type,
          entryType: entry.entryType,
          amount: entry.amount,
          currency: 'USD',
          description: transaction.description,
          createdAt: transaction.createdAt,
        })),
    );
    return { status: 200, body: page(entries, query) };
  }

  private getTransaction(id: string): FakeResponse {
    return found(
      this.transactions().find((transaction) => transaction.id === id),
      'TRANSACTION_NOT_FOUND',
    );
  }
}

/** The services write amounts as JSON numbers with two decimal places. */
export const toJson = (body: unknown) => JSON.stringify(body).replace(/"(-?\d+\.\d{2})"/g, '$1');

const last = (path: string) => path.split('/').at(-1) ?? '';

const toPattern = (path: string) => new RegExp(`^${path.replace(/:id/g, '[^/]+')}$`);

function found(resource: unknown, code: string): FakeResponse {
  if (!resource) {
    return problem(404, code, 'The resource does not exist.');
  }
  return { status: 200, body: resource };
}

function withoutCents(account: FakeAccount): Account {
  const { cents, ...visible } = account;
  void cents;
  return visible;
}

function page<T>(items: T[], query: URLSearchParams) {
  const number = Number(query.get('page') ?? 0);
  const size = Number(query.get('size') ?? 20);
  return {
    content: items.slice(number * size, (number + 1) * size),
    page: number,
    size,
    totalElements: items.length,
    totalPages: Math.ceil(items.length / size),
  };
}

function summarize(payments: Payment[]) {
  const count = (...statuses: string[]) => payments.filter(({ status }) => statuses.includes(status)).length;
  const sum = (...statuses: string[]) =>
    sumMoney(payments.filter(({ status }) => statuses.includes(status)).map(({ amount }) => amount));
  const processed = sum(...SETTLED);
  const refunded = sum('REFUNDED');
  const total = payments.length;
  return {
    totalPayments: total,
    completedPayments: count('COMPLETED', 'REFUND_PENDING'),
    refundedPayments: count('REFUNDED'),
    rejectedPayments: count('REJECTED'),
    failedPayments: count('FAILED'),
    pendingPayments: count(
      'INITIATED',
      'VALIDATING',
      'PROCESSING',
      'RETRY_SCHEDULED',
      'PENDING_CONFIRMATION',
    ),
    manualReviewPayments: count('MANUAL_REVIEW'),
    fraudReviewPayments: count('FRAUD_REVIEW'),
    totalProcessedAmount: processed,
    totalRefundedAmount: refunded,
    netProcessedAmount: fromCents(toCents(processed) - toCents(refunded)),
    currency: 'USD',
    successRate: total === 0 ? null : 90,
  };
}

function summarizeFraud(payments: Payment[]): FraudSummary {
  const held = payments.filter(({ status }) => status === 'FRAUD_REVIEW');
  const blocked = payments.filter(({ status }) => status === 'REJECTED');
  const total = payments.length;
  const share = (count: number) => (total === 0 ? 0 : Math.round((count / total) * 10_000) / 100);
  const allowed = total - held.length - blocked.length;
  return {
    totalAssessments: total,
    allowedPayments: allowed,
    blockedPayments: blocked.length,
    reviewPayments: held.length,
    averageRiskScore: total === 0 ? null : 12.5,
    highRiskPayments: blocked.length,
    attemptedAmountBlocked: sumMoney(blocked.map(({ amount }) => amount)),
    attemptedAmountHeld: sumMoney(held.map(({ amount }) => amount)),
    currency: 'USD',
    mostTriggeredRules:
      total === 0
        ? []
        : [
            { ruleCode: 'HIGH_TRANSACTION_AMOUNT', triggered: held.length + blocked.length },
            { ruleCode: 'HARD_TRANSACTION_LIMIT', triggered: blocked.length },
          ],
    decisionDistribution: { ALLOW: share(allowed), REVIEW: share(held.length), BLOCK: share(blocked.length) },
  };
}

function toAlert(payment: Payment): FraudAlert {
  const blocked = payment.status === 'REJECTED';
  return {
    id: payment.id.replace(/^\d{8}/, '00000006'),
    assessmentId: payment.id.replace(/^\d{8}/, '00000008'),
    paymentId: payment.id,
    accountId: payment.sourceAccountId,
    severity: blocked ? 'HIGH' : 'MEDIUM',
    riskScore: blocked ? 100 : 60,
    status: 'OPEN',
    reason: blocked
      ? 'The amount is above the limit for a single transaction.'
      : 'The amount is much higher than usual.',
    createdAt: payment.createdAt,
  };
}

function toTransactions(payment: Payment): LedgerTransaction[] {
  const number = payment.id.slice(9);
  const { amount, sourceAccountId, destinationAccountId } = payment;
  const entries = (debited: string, credited: string): LedgerTransaction['entries'] => [
    { accountId: debited, accountCode: null, entryType: 'DEBIT', amount },
    { accountId: credited, accountCode: null, entryType: 'CREDIT', amount },
  ];
  const transfer: LedgerTransaction = {
    id: `00000010-${number}`,
    referenceId: `00000011-${number}`,
    type: 'TRANSFER',
    amount,
    currency: 'USD',
    description: payment.description,
    reversalOf: null,
    createdAt: payment.createdAt,
    entries: entries(sourceAccountId, destinationAccountId),
  };
  if (payment.status !== 'REFUNDED') {
    return [transfer];
  }
  const reversal: LedgerTransaction = {
    ...transfer,
    id: `00000012-${number}`,
    referenceId: `00000013-${number}`,
    type: 'REVERSAL',
    description: 'Customer requested refund',
    reversalOf: transfer.id,
    createdAt: payment.updatedAt,
    entries: entries(destinationAccountId, sourceAccountId),
  };
  return [reversal, transfer];
}

const NOTIFICATIONS: Record<string, [type: string, title: string, text: (amount: string) => string]> = {
  COMPLETED: [
    'PAYMENT_COMPLETED',
    'Payment completed',
    (amount) => `Your payment of ${amount} was completed.`,
  ],
  FRAUD_REVIEW: [
    'PAYMENT_HELD_FOR_REVIEW',
    'Payment held for review',
    (amount) => `Your payment of ${amount} is being reviewed before it is sent. No money was moved.`,
  ],
  REFUNDED: ['REFUND_RECEIVED', 'Refund received', (amount) => `Your payment of ${amount} was refunded.`],
};

function toNotification(payment: Payment, index: number): Notification {
  const [type, title, text] = NOTIFICATIONS[payment.status] ?? [
    'PAYMENT_REJECTED',
    'Payment rejected',
    (amount: string) => `Your payment of ${amount} was rejected and no money was moved.`,
  ];
  return {
    id: uuid(5, index + 1),
    accountId: payment.sourceAccountId,
    paymentId: payment.id,
    refundId: null,
    type,
    title,
    message: `${text(formatMoney(payment.amount))} Reference: ${payment.paymentReference}.`,
    status: index < 3 ? 'DELIVERED' : 'READ',
    occurredAt: payment.updatedAt,
    createdAt: payment.updatedAt,
    readAt: index < 3 ? null : payment.updatedAt,
  };
}

const RECONCILIATION: ReconciliationSummary = {
  clean: false,
  paymentsExamined: 69,
  ledgerTransactionsExamined: 82,
  matchedPayments: 38,
  matchedReversals: 8,
  expectedWithoutCounterpart: 63,
  pendingVerification: 0,
  confirmedDiscrepancies: 0,
  highSeverityFindings: 0,
  inconclusiveRecords: 100,
  acknowledgedExceptions: 4,
  acknowledgedTestArtifacts: 0,
  openCases: 100,
  resolvedCases: 0,
  acknowledgedCases: 4,
  amountsUnderInvestigation: [],
  inconclusiveAmounts: [{ currency: 'USD', amount: '10000.00' }],
  acknowledgedExceptionAmounts: [{ currency: 'USD', amount: '400.00' }],
  acknowledgedTestArtifactAmounts: [],
  lastSuccessfulRunAt: '2026-12-30T21:05:00Z',
  lastFullRunAt: '2026-12-30T06:00:00Z',
  latestRunResult: 'DISCREPANCIES',
  ledger: {
    checkedAt: '2026-12-30T21:05:00Z',
    consistent: true,
    systemFunding: '123450.00',
    customerLiabilities: '123450.00',
    currency: 'USD',
  },
};
