# Service boundaries

This document defines what each service is responsible for and which data it
owns. All of this is implemented.

## Rules

1. Each service owns its data. No other service may read or write its tables.
2. Services exchange information only through HTTP APIs and events.
3. Only the ledger service creates or changes financial balances and entries.
4. A copy of another service's data is never authoritative.
5. External clients never initiate ledger postings. The API gateway exposes
   ledger data for reading only.

[ADR 003](../adr/003-service-database-ownership.md) explains how database
ownership is enforced.

## Ownership

| Service                  | Owns                                                         | Does not own                          |
| ------------------------ | ------------------------------------------------------------ | ------------------------------------- |
| `api-gateway`            | The list of approved endpoints, and rate limits and visitors' sessions in Redis | Business data or business rules       |
| `account-service`        | Customers, account metadata, account lifecycle, requests for wallets, which demo workspaces exist, and runs of simulations | Account balances                      |
| `payment-service`        | Payments, refunds, payment status, idempotency records, and operators' decisions about payments | Balances or ledger entries            |
| `ledger-service`         | Balances, immutable ledger entries and its idempotency records | Customer details or payment lifecycle |
| `fraud-service`          | Fraud rules, risk assessments, alerts and its record of payment attempts | The decision to complete a payment    |
| `notification-service`   | Notification records, read status and processed event IDs    | The events that trigger notifications |
| `reconciliation-service` | Reconciliation runs, findings, investigation cases and copies for comparison | Correction of financial records       |

## Boundaries that are easy to blur

### Requests of clients

The [gateway](api-gateway.md) decides whether a request may pass, and nothing else. It does not know what a
payment is, never changes an answer of a service and never repeats a request. Services call each other
directly, so the gateway has no part in a payment that has started.

### Demo workspaces

The account service decides who gets a workspace, for how long, and when it is removed. It fills a new one by using the
public functions of the other services, with fixed idempotency keys. Each service still stores and removes only its own
records, and refuses to remove a workspace while it has unfinished work there. The gateway only remembers which
session belongs to which workspace. See [Demo workspaces](demo-workspaces.md).

### Simulations

The account service runs the scenarios of the [Simulation Lab](simulation-lab.md), because it already manages the
workspaces. It only uses the APIs of the other services, decides nothing about money and compares what they have
stored. The payment service owns the three controlled failures, and accepts them from nobody else.

### Accounts and balances

The account service knows who owns an account and whether it is active. The
ledger service knows how much money it holds. The account service does not store
a balance, because a second copy could disagree with the ledger.

A new account needs a wallet in the ledger. The account service [asks for it](../adr/025-automatic-wallets.md) after
the account exists and repeats this until the ledger confirms. The wallet is empty. The account service
never changes a balance itself. Its only deposits are the virtual money for new demo workspaces.

### Payments and transfers

A payment is a customer's request and has a lifecycle, including pending, failed
and refunded states. A transfer is the financial movement that results from it.
The payment service orchestrates the work and decides whether to request a
transfer. The ledger service decides whether the transfer is financially valid,
and applies the debit and credit atomically in its own database.

If the response to a transfer request is lost, only the ledger knows the outcome.
The payment service [recovers it](payment-recovery.md) instead of assuming failure.

### Frozen accounts

The account service records that an account is frozen. The ledger service checks the
status before each deposit or transfer and refuses if it cannot. The payment service
also checks it, to reject a payment early.

The ledger does not store the status. A freeze that happens while a transfer is being
posted may therefore come too late to stop it. See
[Consistency limits](financial-transaction-flow.md#account-status).

### Refunds

The payment service checks that a refund is allowed and tracks its progress. The
ledger service records it as new compensating entries and leaves the original
entries unchanged.

### Fraud results

The fraud service decides how risky a payment is and what should happen to it. The payment
service applies that decision and owns the resulting status. It keeps a copy of the decision,
the score and the names of the triggered rules, but not their thresholds or measured values.

The fraud service records attempted payments to recognise patterns. These are not balances or
settled amounts, which only the ledger knows.

### Notifications

The notification service learns everything it needs from payment events. It does not call the
account service, so it knows account IDs but no names or addresses. It never decides
anything about a payment, and a failed notification has no effect on one.

### Events

The producer of an event owns its format. The payment service states what happened to a
payment, and the ledger service what was posted. Other services may store what they read, but
such a copy is never authoritative. See [Kafka event contracts](kafka-event-contracts.md).

### Reconciliation

The reconciliation service obtains payment and ledger information through events
and APIs, never by querying the other services' databases. It reports mismatches
but does not repair them. A case is closed by new evidence from the owners of the data. See
[Financial reconciliation](financial-reconciliation.md).

### Operators' decisions

A decision about a held or unclear payment belongs to the payment service, because it changes a
payment. It never goes directly to the ledger. The reconciliation service owns the investigation of
differences and cannot decide about payments. See [Manual review](manual-review.md).

## Dependencies

| Service                  | Calls synchronously              | Consumes events from |
| ------------------------ | -------------------------------- | -------------------- |
| `api-gateway`            | All services, approved endpoints only | None            |
| `account-service`        | Ledger to open wallets. All services, to prepare and remove demo workspaces and to run simulations | None |
| `payment-service`        | Account, fraud and ledger        | None                 |
| `ledger-service`         | Account                          | None                 |
| `fraud-service`          | None                             | Payment              |
| `notification-service`   | None                             | Payment              |
| `reconciliation-service` | Payment and ledger, read only    | Payment and ledger   |

The payment and ledger services publish through a
[transactional outbox](transactional-outbox.md), and consumers tolerate duplicate events.

The services share no business code. The shared modules are purely technical:
[`libs/workspace`](../../libs/workspace), which separates [workspaces](../database/workspaces.md) and
[authenticates services](../adr/027-authenticated-service-calls.md),
[`libs/transactional-outbox`](../../libs/transactional-outbox), which
[ADR 011](../adr/011-transactional-outbox.md#a-shared-library) explains, and
[`libs/operator-access`](../../libs/operator-access), which
[protects operator functions](manual-review.md#operator-protection).

The ledger service depends on the account service only to check accounts before it
posts. Financial rules are enforced entirely within its own database, and reads and
reversals work while the account service is down. The account service in turn creates accounts while the ledger
service is down, and their wallets follow.
