# System overview

This document describes the target architecture of PayEngine. Unless a section
says otherwise, it describes planned behaviour. The
[README](../../README.md#implementation-status) lists what is implemented.

## Purpose

PayEngine simulates moving virtual money between accounts. Its main concern is
correctness: a payment must have its financial effect exactly once, or not at
all, even when requests are retried, services fail or events arrive twice.

## Current state

Seven Spring Boot services run. Six have business functionality, each with its own PostgreSQL database. The seventh is
the gateway. All of them offer metrics, traces and logs, which an optional
[monitoring system](../observability/overview.md) collects. A web frontend uses the gateway:

- The [frontend](../frontend/frontend-architecture.md) is a web application that uses only the API gateway.
- The API gateway knows the session of each visitor, forwards approved requests and limits their number with Redis. See
  [API gateway architecture](api-gateway.md).
- The account service manages customers and accounts, and has the ledger service open a wallet for each new
  account. See [ADR 025](../adr/025-automatic-wallets.md). It also prepares and removes demo workspaces
  and runs the [Simulation Lab](simulation-lab.md).
- The ledger service posts simulated deposits, transfers and reversals, and calls the
  account service to check accounts. See
  [Financial transaction flow](financial-transaction-flow.md).
- The payment service coordinates payments and full refunds, and recovers unfinished
  ones. See [Payment orchestration](payment-orchestration.md).
- The fraud service assesses each payment before the transfer. See
  [Fraud detection engine](fraud-detection-engine.md).
- The notification service creates simulated notifications from payment events. See
  [Event-driven architecture](event-driven-architecture.md).
- The reconciliation service checks that payments and the ledger agree. See
  [Financial reconciliation](financial-reconciliation.md).

Operators decide about payments that were held or have an unknown outcome. See
[Manual review](manual-review.md).

## Workspaces

Every record belongs to a workspace. Each anonymous visitor gets a temporary one, and everything from local development
is in the development workspace. All workspaces share the same services, databases and topics:

```mermaid
flowchart LR
    V["Visitor"] -->|"session"| GW["api-gateway"]
    GW -->|"workspace of the session"| S["Services"]
    S -->|"workspace of the request"| DB[("PostgreSQL<br/>shows only this workspace")]
    S -->|"workspace in each event"| K[("Kafka")]
    K -->|"workspace of the event"| S
```

The gateway decides once which workspace a request belongs to. From there, it travels with every call, database
connection, event and piece of background work. See [Demo workspaces](demo-workspaces.md) and
[Security architecture](security.md).

## Payment flow

```mermaid
sequenceDiagram
    actor Client
    participant GW as api-gateway
    participant PAY as payment-service
    participant ACC as account-service
    participant FRA as fraud-service
    participant LED as ledger-service
    participant K as Kafka

    Client->>GW: Create payment with idempotency key
    GW->>PAY: Forward with correlation ID
    PAY->>PAY: Record payment and idempotency key
    PAY->>ACC: Check account status
    PAY->>FRA: Assess risk
    FRA-->>PAY: ALLOW
    PAY->>LED: Post transfer
    LED->>ACC: Check that both accounts are active
    LED->>LED: Write debit, credit and balances atomically
    LED-->>PAY: Transfer posted
    PAY->>PAY: Complete payment and write outbox event
    PAY-->>Client: Payment result
    PAY--)K: Publish payment event from outbox
```

If the fraud service answers `BLOCK`, the payment is rejected. If it answers `REVIEW`, the
payment is held, and no transfer is requested unless an operator approves it.

The notification, fraud and reconciliation services consume the published events. Consuming events is never part of a
client's request, so an outage of the notification or reconciliation service does not block payments. The ledger
service publishes its postings through an outbox of its own.

The payment service orchestrates the transfer, and the ledger service performs it.
The API gateway exposes ledger data for reading, but clients can never initiate a ledger posting
through it.

## Communication

| Style             | Used when                                       | Examples                              |
| ----------------- | ----------------------------------------------- | ------------------------------------- |
| Synchronous HTTP  | The caller needs the answer in order to proceed | Account check, risk check, transfer   |
| Kafka events      | Other services react to something that happened | Notifications, payment outcomes for fraud rules, reconciliation |

## Consistency

- **Within the ledger:** the debit entry, credit entry and balance updates of a
  transfer commit in one transaction in the ledger service's database. This is
  implemented.
- **Between services:** there are no distributed transactions. The payment
  service tracks each payment's state and safely retries unfinished steps. This is
  implemented.
- **Duplicate requests:** idempotency keys are stored durably. Repeating a
  request has no further financial effect. This is implemented for payments, refunds
  and ledger postings.
- **Publishing events:** a service writes each event to an outbox table in the
  same transaction as its state change, and a separate step publishes it. This is
  implemented for the payment and ledger services.
- **Consuming events:** delivery is at least once, so consumers must recognise
  events they have already processed. This is implemented in the notification, fraud and
  reconciliation services.

## Ambiguous outcomes

A failed call does not prove that nothing happened. The ledger may commit a
transfer and the response may then be lost, so the payment service cannot tell
success from failure. Treating this as a failure could charge a customer for a
failed payment, and repeating it blindly could move the money twice.

The payment workflow therefore recovers in these steps:

1. The payment service stores the transfer's identifier before calling the ledger.
2. If the outcome is unknown, the payment stays unresolved. It is not marked as
   failed.
3. The payment service asks the ledger for a posting with that identifier, including
   after its own restart.
4. If there is none, it repeats the request with the same identifier. Should the first
   request commit after all, the ledger recognises the identifier and does not post
   again.

This is implemented. [Payment recovery](payment-recovery.md) describes it in detail.

```mermaid
sequenceDiagram
    participant PAY as payment-service
    participant LED as ledger-service

    PAY->>PAY: Store transfer ID
    PAY->>LED: Post transfer
    LED->>LED: Commit entries and balances
    LED--xPAY: Response lost
    Note over PAY: Outcome unknown, payment stays unresolved
    PAY->>LED: Find posting with this ID
    LED-->>PAY: Original transaction
    PAY->>PAY: Complete payment
```

## Failure handling

All of this is implemented.

| Failure                                    | Intended behaviour                                                         |
| ------------------------------------------ | -------------------------------------------------------------------------- |
| Redis unavailable                          | The gateway refuses new requests. Payments in progress continue. After a restart, visitors launch again |
| A session ends during a payment            | The payment still reaches its outcome. Then the records of the workspace are removed |
| A service stops while a workspace is prepared | The next attempt continues where it stopped, or the visitor sees a failure after two minutes |
| A service stops during a simulation        | The simulation waits or is continued by another worker. It never repeats a payment |
| Response of the payment service is lost    | The client learns that the outcome is unknown and repeats the request with the same key |
| Transfer request times out                 | Outcome is unknown, so look it up and retry with the same identifier       |
| Ledger unavailable                         | Payment stays incomplete and no money moves. Wallets of new accounts are opened later |
| Fraud service unavailable                  | New payments wait and no money moves. They are held for review after the last attempt |
| Kafka unavailable                          | Events wait in the outbox and payments continue                            |
| Notification or reconciliation unavailable | Events are processed after recovery                                        |
| Payment and ledger disagree                | Reconciliation reports the mismatch and does not change financial records  |
| Payment or ledger service unavailable during reconciliation | The run is incomplete and reports no missing records       |

## Shared conventions

- Monetary values use `BigDecimal`, never `float` or `double`.
- USD is the only supported currency at first.
- Identifiers are UUIDs and timestamps are stored in UTC.
- Configuration comes from environment variables. Credentials are never stored
  in the repository.
- A correlation ID follows each request through every service. Every
  service logs it and returns it, and events contain it.
