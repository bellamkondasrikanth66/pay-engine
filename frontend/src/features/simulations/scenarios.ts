import {
  CopyCheckIcon,
  HourglassIcon,
  LayersIcon,
  type LucideIcon,
  MailWarningIcon,
  PlugZapIcon,
  ScaleIcon,
  SearchCheckIcon,
  ShieldAlertIcon,
  Undo2Icon,
  WalletIcon,
  WifiOffIcon,
} from 'lucide-react';

/**
 * What the pages explain about a scenario. What a scenario does, its amounts and its results always
 * come from the account service.
 */
export type Explanation = {
  icon: LucideIcon;
  /** The problem from the view of a customer or a business */
  problem: string;
  /** What a run leaves behind */
  impact: string;
  why: string;
  how: string;
  pattern: string;
  without: string;
  /** The mechanisms of the services that make it work */
  implementation: string[];
  /** What an engineer can use elsewhere */
  takeaway: string;
  /** Path in the repository, and the name of the document */
  documents: [path: string, title: string][];
};

const EXPLANATIONS: Record<string, Explanation> = {
  'duplicate-payment': {
    icon: CopyCheckIcon,
    problem:
      'A customer clicks Pay again because the first click seems to do nothing. Browsers, apps and networks repeat requests as well.',
    impact: '$100.00 moves once between two accounts of this simulation.',
    why: 'A client that gets no answer cannot know whether its request was lost or only the answer. Repeating it is the only way to find out, so repeated requests are normal.',
    how: 'The client sends the same idempotency key with each repetition. The payment service stores that key in the same transaction as the payment, and a unique constraint lets only one request win. The others get the stored payment back. The ledger has a key of its own for the same reason.',
    pattern:
      'Durable idempotency: a repeated request is answered again, but its financial effect happens once.',
    without: 'Five clicks would take $500.00 instead of $100.00.',
    implementation: [
      'The same idempotency key for every repetition',
      'A PostgreSQL unique constraint that lets one request win',
      'Key and payment stored in one transaction',
      'A separate idempotency key for the ledger posting',
    ],
    takeaway:
      'Retries are safe when the key is stored in the same transaction as its effect, and a database constraint decides which request wins.',
    documents: [
      ['docs/adr/008-payment-idempotency.md', 'Payment idempotency'],
      ['docs/adr/006-durable-idempotency.md', 'Durable idempotency in the ledger'],
    ],
  },
  'concurrent-payments': {
    icon: LayersIcon,
    problem:
      'Several payments reach the same account at the same moment, and together they ask for more than it holds.',
    impact: '$200.00 moves in two transfers between two accounts of this simulation.',
    why: 'Each request on its own looks fine. If all of them read the balance before the first one changes it, every one of them sees $250.00.',
    how: 'The ledger locks the rows of both wallets in a fixed order, checks the balance while it holds the locks, and writes the new balances and the entries in the same transaction. The other payments wait for their turn and then see the real balance. A database constraint forbids negative balances as a second barrier.',
    pattern: 'Pessimistic row-level locking within one database transaction.',
    without:
      'With a simple "read, then update", all five payments could pass the check, and the account would pay out $500.00 although it holds $250.00.',
    implementation: [
      'Pessimistic row locks, always taken in the same order',
      'The balance check while the locks are held',
      'Balances and ledger entries written in one transaction',
      'A CHECK constraint against negative balances',
    ],
    takeaway:
      'Check a balance in the transaction that changes it, while its row is locked. A check that was made earlier proves nothing.',
    documents: [
      ['docs/adr/005-financial-concurrency-control.md', 'Financial concurrency control'],
      ['docs/architecture/double-entry-accounting.md', 'Double-entry accounting'],
    ],
  },
  'insufficient-balance': {
    icon: WalletIcon,
    problem: 'A customer tries to send more money than the account holds.',
    impact: 'None. The payment is stored as rejected, and no money moves.',
    why: 'The balance can change until the last moment, so a check in the browser or in another service proves nothing.',
    how: 'The ledger checks the balance in the transaction that would move the money. If it is too low, nothing is written. The payment service then stores the rejection together with its reason.',
    pattern:
      'Atomic validation: the check and the change belong to one transaction, and either both happen or neither.',
    without: 'An account could become negative, or one side of a transfer could be booked without the other.',
    implementation: [
      'The balance check inside the posting transaction',
      'A rejection that is stored with its error code',
      'A CHECK constraint against negative balances',
    ],
    takeaway:
      'Only the service that owns the balance can decide whether it is sufficient, and only at the moment of the transfer.',
    documents: [
      ['docs/architecture/financial-transaction-flow.md', 'Financial transaction flow'],
      ['docs/adr/002-ledger-as-financial-source-of-truth.md', 'The ledger as the source of truth'],
    ],
  },
  'high-value-payment': {
    icon: SearchCheckIcon,
    problem:
      'A payment is much larger than usual. It may be legitimate, but somebody should look at it first.',
    impact: 'None. The payment stays on hold, and no money moves.',
    why: 'Rules cannot always tell fraud from an unusual purchase. Declining everything suspicious would turn good customers away.',
    how: 'The payment service asks the fraud service before it contacts the ledger. From $5,000.00, the rules ask for a review. The payment is then held until an operator decides. A held payment can still be approved, while a rejected one is final. Visitors cannot approve payments.',
    pattern: 'Risk-based screening before the financial transaction.',
    without: 'A large fraudulent payment would be complete before anybody has seen it.',
    implementation: [
      'A risk assessment before the ledger is called',
      'A held state that is stored with the payment',
      'A review by an operator, outside of this sandbox',
    ],
    takeaway:
      'Put the decision before the transfer. A held payment can still be approved, while a completed one has to be reversed.',
    documents: [
      ['docs/architecture/fraud-detection-engine.md', 'Fraud detection engine'],
      ['docs/architecture/manual-review.md', 'Manual review'],
    ],
  },
  'fraudulent-payment': {
    icon: ShieldAlertIcon,
    problem: 'A payment carries such a high risk that it must not go through at all.',
    impact: 'None. The payment is stored as rejected, and no money moves.',
    why: 'Money that has left an account is hard to get back, so the decision has to come before the transfer.',
    how: 'The account has enough money, so only the fraud rules can stop this payment. From $10,000.00, they decline it. The ledger never receives a request. The customer only learns that the payment was declined, because the exact rule would help an attacker.',
    pattern: 'Rule-based fraud prevention as a mandatory step of the payment workflow.',
    without: 'The ledger would carry out the payment, because the balance is sufficient.',
    implementation: [
      'A mandatory fraud check before each transfer',
      'Configurable rules with a risk assessment',
      'A general reason for the customer, without the rule',
    ],
    takeaway:
      'Prevention has to be a step that no payment can skip, and not a report that somebody reads afterwards.',
    documents: [
      ['docs/architecture/risk-scoring.md', 'Risk scoring'],
      ['docs/adr/014-synchronous-risk-assessment.md', 'Synchronous risk assessment'],
    ],
  },
  'lost-response': {
    icon: WifiOffIcon,
    problem:
      'The money has moved, but the connection breaks before the payment service hears about it. Was the customer charged or not?',
    impact: '$100.00 moves once between two accounts of this simulation.',
    why: 'No network can guarantee that an answer arrives. After a timeout, "it failed" and "it worked" look exactly the same.',
    how: 'The ledger commits the real transfer, and the payment service then discards the answer for this one payment. It stores that the outcome is unknown, and never guesses. Its normal recovery later asks the ledger for the stored reference, finds the transfer and completes the payment. Nothing is sent or reversed blindly.',
    pattern: 'Recovery of ambiguous outcomes with a durable reference and an idempotent posting.',
    without:
      'A blind repetition could charge the customer twice, and a blind cancellation could lose a payment.',
    implementation: [
      'A ledger reference that is stored before the transfer',
      'A state of its own for an unknown outcome',
      'A lookup by reference instead of a blind repetition',
      'Idempotent ledger postings',
      'A scheduled recovery',
    ],
    takeaway:
      'A timeout is not a failure. Store that the outcome is unknown, ask for proof, and decide only then.',
    documents: [
      ['docs/architecture/payment-recovery.md', 'Payment recovery'],
      ['docs/adr/009-ambiguous-outcome-recovery.md', 'Recovery of ambiguous outcomes'],
      ['docs/adr/034-controlled-failures.md', 'How a failure is simulated safely'],
    ],
  },
  'service-outage': {
    icon: PlugZapIcon,
    problem: 'A service that is needed for the payment is down for a moment, for example during an update.',
    impact: '$100.00 moves once between two accounts of this simulation.',
    why: 'In a distributed system, some part is always being restarted, overloaded or unreachable.',
    how: 'The first attempt of this one payment ends as if the ledger could not be reached. No service is really stopped. The payment service stores a retry with a growing delay. The normal recovery picks it up, checks the accounts again and sends the transfer with the same reference.',
    pattern: 'Retry with backoff from durable state. The stored workflow survives even a restart.',
    without:
      'The payment would be lost, or it would depend on the customer to try again at the right moment.',
    implementation: [
      'Retries that are stored in the database',
      'A growing delay between the attempts',
      'The same ledger reference for each attempt',
      'Leases, so that one worker at a time handles a payment',
    ],
    takeaway:
      'A retry belongs in durable state and not in a request that waits. Then it survives a restart as well.',
    documents: [
      ['docs/architecture/payment-recovery.md', 'Payment recovery'],
      ['docs/architecture/payment-orchestration.md', 'Payment orchestration'],
    ],
  },
  'delayed-notification': {
    icon: MailWarningIcon,
    problem: 'The payment is complete, but the message about it takes a while. Is the money safe?',
    impact: '$100.00 moves once between two accounts of this simulation.',
    why: 'Messages travel through a broker. It may be slow or unavailable, and a payment must not wait for it.',
    how: 'The payment service stores the event in the same transaction as the completed payment, and publishes it later. Here, the first publication of this one event is scheduled five seconds later. Kafka and all other events are not affected. The notification service remembers which events it has seen, so a repeated delivery creates no second message.',
    pattern: 'Transactional outbox, at-least-once delivery and deduplication by the consumer.',
    without:
      'A payment could fail only because a message could not be sent, or complete without anybody ever hearing about it.',
    implementation: [
      'An outbox table, written in the transaction of the payment',
      'Publication with retries until Kafka has confirmed the event',
      'At-least-once delivery',
      'Deduplication by event in the Notification Service',
    ],
    takeaway:
      'Store an event together with the change that it describes. A message can then be late without being forgotten, and it never holds up the payment.',
    documents: [
      ['docs/architecture/transactional-outbox.md', 'Transactional outbox'],
      ['docs/architecture/event-delivery-guarantees.md', 'Event delivery guarantees'],
    ],
  },
  'payment-refund': {
    icon: Undo2Icon,
    problem: 'A customer gets the money back, and the books must still show everything that has happened.',
    impact: '$200.00 moves from one account of this simulation to the other, and back again.',
    why: 'If the original transfer were deleted, nobody could later explain the balances, the receipts or an audit.',
    how: 'The refund posts a new transaction with the opposite entries, which points to the original one. The ledger allows only one reversal for each transfer, and the refund has an idempotency key. Ledger entries can never be changed or deleted, which the database enforces.',
    pattern: 'Compensating transactions in an immutable, append-only ledger.',
    without: 'History would be lost, and a repeated refund could pay the money back twice.',
    implementation: [
      'A reversal with the opposite entries and a reference to the original',
      'A unique constraint that allows one reversal for each transfer',
      'Database triggers that refuse changes to ledger entries',
      'An idempotency key for the refund',
    ],
    takeaway: 'Correct financial history by adding to it, and never by changing it.',
    documents: [
      ['docs/architecture/double-entry-accounting.md', 'Double-entry accounting'],
      ['docs/architecture/payment-orchestration.md', 'Payment orchestration'],
    ],
  },
  'financial-integrity': {
    icon: ScaleIcon,
    problem: 'How can anybody be sure that the books are right, and not only that no error was reported?',
    impact: 'None. The check only reads.',
    why: 'Payments and ledger are stored by different services. Every one of them could be correct on its own while they contradict each other.',
    how: 'The ledger compares its balances with its entries. This check then reads the payments and the ledger independently and compares them one by one, for your workspace and for your simulations. It reports what it could not examine instead of leaving it out.',
    pattern: 'Double-entry accounting with independent reconciliation.',
    without: 'A silent difference would only be found when a customer complains, or never.',
    implementation: [
      'Equal debits and credits in every posting',
      'Balances that are recalculated from their entries',
      'Payments and postings compared one by one',
      'Read-only access to both services',
    ],
    takeaway: 'Books can be trusted when something that did not write them can prove that they are right.',
    documents: [
      ['docs/architecture/financial-reconciliation.md', 'Financial reconciliation'],
      ['docs/adr/016-independent-financial-reconciliation.md', 'Independent reconciliation'],
    ],
  },
};

export const explain = (scenario: string): Explanation | undefined => EXPLANATIONS[scenario];

/** For a scenario that the service has and this version of the page does not know. */
export const iconOf = (scenario: string): LucideIcon => EXPLANATIONS[scenario]?.icon ?? HourglassIcon;

/** Shown first, because they explain the most important guarantees. */
const FEATURED = ['duplicate-payment', 'concurrent-payments', 'lost-response'];

export const isFeatured = (scenario: string): boolean => FEATURED.includes(scenario);
