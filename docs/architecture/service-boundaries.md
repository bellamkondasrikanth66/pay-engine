# Service boundaries

This document defines what each service is responsible for and which data it
owns. The account service follows these boundaries today. The other services have
no business functionality yet, so their boundaries are the target design.

## Rules

1. Each service owns its data. No other service may read or write its tables.
2. Services exchange information only through HTTP APIs and events.
3. Only the ledger service creates or changes financial balances and entries.
4. A copy of another service's data is never authoritative.
5. External clients never initiate ledger postings. The API gateway may expose
   ledger data for reading only.

[ADR 003](../adr/003-service-database-ownership.md) explains how database
ownership is enforced.

## Ownership

| Service                  | Owns                                                         | Does not own                          |
| ------------------------ | ------------------------------------------------------------ | ------------------------------------- |
| `api-gateway`            | Routing and rate-limit configuration                         | Business data or business rules       |
| `account-service`        | Customers, account metadata and account lifecycle            | Account balances                      |
| `payment-service`        | Payments, refunds, payment status and idempotency records    | Balances or ledger entries            |
| `ledger-service`         | Balances, transfers and immutable ledger entries             | Customer details or payment lifecycle |
| `fraud-service`          | Fraud rules, risk assessments and alerts                     | The decision to complete a payment    |
| `notification-service`   | Notification records and delivery status                     | The events that trigger notifications |
| `reconciliation-service` | Reconciliation runs and detected mismatches                  | Correction of financial records       |

## Boundaries that are easy to blur

### Accounts and balances

The account service knows who owns an account and whether it is active. The
ledger service knows how much money it holds. The account service does not store
a balance, because a second copy could disagree with the ledger.

### Payments and transfers

A payment is a customer's request and has a lifecycle, including pending, failed
and refunded states. A transfer is the financial movement that results from it.
The payment service orchestrates the work and decides whether to request a
transfer. The ledger service decides whether the transfer is financially valid,
and applies the debit and credit atomically in its own database.

If the response to a transfer request is lost, only the ledger knows the outcome.
The payment service has to
[recover it](system-overview.md#ambiguous-outcomes) instead of assuming failure.

### Frozen accounts

The account service records that an account is frozen. The payment service will be
responsible for checking the status before it requests a transfer.

### Refunds

The payment service checks that a refund is allowed and tracks its progress. The
ledger service records it as new compensating entries and leaves the original
entries unchanged.

### Fraud results

The fraud service returns a risk assessment. The payment service applies it to
the payment.

### Reconciliation

The reconciliation service obtains payment and ledger information through events
and APIs, never by querying the other services' databases. It reports mismatches
but does not repair them.

## Dependencies

| Service                  | Calls synchronously              | Consumes events from |
| ------------------------ | -------------------------------- | -------------------- |
| `api-gateway`            | Services with public APIs        | None                 |
| `account-service`        | None                             | None                 |
| `payment-service`        | Account, fraud and ledger        | None                 |
| `ledger-service`         | None                             | None                 |
| `fraud-service`          | None                             | None                 |
| `notification-service`   | None                             | Payment              |
| `reconciliation-service` | Payment and ledger, when needed  | Payment and ledger   |

Kafka will be introduced in a later phase, with reliable publishing through an
outbox and consumers that tolerate duplicate events.

The ledger service depends on no other service, so financial rules can be
enforced and tested in isolation.
