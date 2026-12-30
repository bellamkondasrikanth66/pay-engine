# Payment orchestration

The payment service coordinates a payment across four services without a distributed
transaction. It stores every step before acting on it, so another worker can continue
from the stored state after a crash.

## Responsibilities

| Service          | Role in a payment                                                       |
| ---------------- | ----------------------------------------------------------------------- |
| Payment service  | Records the request, its status and history, and decides what to do next |
| Account service  | Says whether both accounts exist and are active                         |
| Fraud service    | Decides whether the payment may continue, must be held or is declined   |
| Ledger service   | Decides whether the transfer is possible and moves the money            |

The payment service never reads or calculates a balance.

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> INITIATED
    INITIATED --> VALIDATING
    VALIDATING --> PROCESSING: Accounts are active and fraud service allows
    VALIDATING --> REJECTED: Account missing or frozen, or payment declined
    VALIDATING --> FRAUD_REVIEW: Held by the fraud screening
    VALIDATING --> RETRY_SCHEDULED: Account or fraud service unavailable
    RETRY_SCHEDULED --> VALIDATING: Retry is due
    PROCESSING --> COMPLETED: Ledger confirmed
    PROCESSING --> REJECTED: Ledger refused
    PROCESSING --> RETRY_SCHEDULED: Certainly not sent or not posted
    PROCESSING --> PENDING_CONFIRMATION: Outcome unknown
    PROCESSING --> FAILED: Certainly not posted, no retries left
    PENDING_CONFIRMATION --> COMPLETED: Ledger confirmed
    PENDING_CONFIRMATION --> MANUAL_REVIEW: Not proven after all retries
    COMPLETED --> REFUND_PENDING: Refund requested
    REFUND_PENDING --> REFUNDED: Reversal confirmed
    REFUND_PENDING --> COMPLETED: Refund refused
    REFUND_PENDING --> MANUAL_REVIEW: Reversal unclear
    FRAUD_REVIEW --> VALIDATING: Operator approves or has it assessed
    FRAUD_REVIEW --> REJECTED: Operator rejects
    MANUAL_REVIEW --> COMPLETED: Transfer found in the ledger
    MANUAL_REVIEW --> REFUNDED: Reversal found in the ledger
```

Less common changes are not drawn:

- `INITIATED`, `VALIDATING` and `RETRY_SCHEDULED` can also end in `FAILED`, or in `FRAUD_REVIEW`
  if the payment could never be screened.
- `PROCESSING` ends in `MANUAL_REVIEW` if the ledger's records contradict the payment.
- `PENDING_CONFIRMATION` never ends in `REJECTED` or `FAILED`. See
  [A refusal does not settle an earlier request](payment-recovery.md#a-refusal-does-not-settle-an-earlier-request).

`PaymentStatus` defines every allowed change, and all others are refused.

`FRAUD_REVIEW` and `MANUAL_REVIEW` both wait for a person, but they mean different things. In
`FRAUD_REVIEW`, nothing was sent to the ledger, so no money moved. In `MANUAL_REVIEW`, that is
not known, or the ledger's records contradict the payment. [Manual review](manual-review.md)
describes what an operator can do in each case.

### Four kinds of bad news

| Situation                 | Example                                | Status                 |
| ------------------------- | -------------------------------------- | ---------------------- |
| Business rejection        | Not enough money                       | `REJECTED`             |
| Temporary failure, certainly without effect | Connection refused   | `RETRY_SCHEDULED`      |
| Definite technical failure, certainly without effect | Retries used up | `FAILED`          |
| Unknown outcome           | No response after sending the transfer | `PENDING_CONFIRMATION` |

`FAILED` is a promise that no money moved. A payment with an unknown outcome is either
confirmed later or stays in `MANUAL_REVIEW`. It never becomes `FAILED`.

## Successful payment

```mermaid
sequenceDiagram
    actor C as Client
    participant P as payment-service
    participant DB as payment_db
    participant A as account-service
    participant F as fraud-service
    participant L as ledger-service

    C->>P: Create payment with idempotency key
    P->>DB: Store payment, client key and ledger identifiers
    P->>DB: VALIDATING
    P->>A: Get both accounts
    A-->>P: ACTIVE
    P->>F: Assess payment
    F-->>P: ALLOW
    P->>DB: Assessment
    P->>DB: PROCESSING
    P->>L: Transfer with stored reference and key
    L->>L: Post debit and credit atomically
    L-->>P: Transaction
    P->>P: Check that it matches the payment
    P->>DB: COMPLETED with ledger transaction ID
    P-->>C: 201 Created
```

Each step that writes to `payment_db` is a separate short transaction. None is open
while another service is called.

`PROCESSING` is stored **before** the transfer is sent. A payment that is found in an
earlier status was certainly never sent, and one in `PROCESSING` may have been.

The payment service sends nothing to the ledger without a stored `ALLOW` of the fraud
service, or a `REVIEW` that an [operator has approved](manual-review.md#approving). If there is no answer, the payment waits.
[Fraud detection engine](fraud-detection-engine.md) describes the screening and its outcomes.

## Refund

```mermaid
sequenceDiagram
    actor C as Client
    participant P as payment-service
    participant DB as payment_db
    participant L as ledger-service

    C->>P: Refund payment with idempotency key
    P->>DB: Store refund, payment becomes REFUND_PENDING
    P->>DB: Refund PROCESSING
    P->>L: Reverse the original transaction
    alt Reversal confirmed
        L-->>P: Reversal transaction
        P->>DB: Refund COMPLETED, payment REFUNDED
        P-->>C: 201 Created
    else Recipient has too little money
        L-->>P: 422 INSUFFICIENT_FUNDS
        P->>DB: Refund REJECTED, payment COMPLETED again
        P-->>C: 422 with the refund
    end
```

Refunds are not screened for fraud. They use the same workflow, leases and recovery as payments. The final status of a
refund and that of its payment change in one transaction. After a rejected refund, the
customer can ask again with a new key.

Refund statuses are `INITIATED`, `PROCESSING`, `RETRY_SCHEDULED`,
`PENDING_CONFIRMATION`, `COMPLETED`, `REJECTED`, `FAILED` and `MANUAL_REVIEW`, with the
same meanings as for payments.

## Talking to other services

| Service | Connection timeout | Response timeout |
| ------- | ------------------ | ---------------- |
| Account | 1 second           | 2 seconds        |
| Fraud   | 1 second           | 5 seconds        |
| Ledger  | 1 second           | 10 seconds       |

The HTTP clients never retry by themselves. They report what an answer proves:

| Ledger answer                                         | Conclusion                 |
| ----------------------------------------------------- | -------------------------- |
| `201` with a transaction                              | Posted                     |
| Documented business error, such as `INSUFFICIENT_FUNDS` | Refused, not posted      |
| `LEDGER_BUSY` or `ACCOUNT_SERVICE_UNAVAILABLE`        | Not posted, try later      |
| Connection refused                                    | Never sent, try later      |
| Conflict, such as `DUPLICATE_REFERENCE`               | Needs review               |
| Timeout, broken connection, `500` or anything else    | **Unknown**                |

## Observability

Logs are structured JSON. They include the payment reference, status changes, each
downstream operation with its outcome and duration, and the recovery attempt. They do
not contain request bodies or descriptions.

`X-Correlation-Id` is accepted from the client or generated, returned in the response,
stored with the payment and sent to the account, fraud and ledger services. Recovery keeps
using the original ID. The fraud and ledger services log it, and the account service does not
yet.

## Events

Changes that matter to others are published as events, such as `PAYMENT_COMPLETED`. Each is
stored in the transaction of the status change, and sending it to Kafka is a separate step.
The answer to the client never waits for Kafka. See [Transactional outbox](transactional-outbox.md)
and the [list of payment events](kafka-event-contracts.md#payment-events).
