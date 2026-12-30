# ADR 002: Ledger as the financial source of truth

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Several services handle information about money. The payment service knows what
was requested, the account service knows who owns each account, and customers
need to see balances. If more than one service could change a balance, the copies
could disagree and nothing would determine which one was correct.

## Decision

The ledger service is the only authority on balances and money movement.

- Every transfer creates debit and credit entries with equal totals.
- The entries and the resulting balance changes commit in one database
  transaction.
- Entries are never updated or deleted. Refunds and corrections add new
  compensating entries.
- Each transfer has a unique identifier, so repeating a request cannot move money
  twice.
- Database constraints back up the application's checks, including the rule
  against unauthorized negative balances.
- If another service disagrees with the ledger, the ledger is correct.

The ledger service implements this decision. [ADR 004](004-double-entry-accounting.md)
covers the accounting model, [ADR 005](005-financial-concurrency-control.md) the
locking strategy and [ADR 006](006-durable-idempotency.md) repeated requests.

## Alternatives considered

### Balances in the account service

Keeping an account and its balance together is intuitive. It would mix profile
changes with financial changes and separate balances from the entries that
explain them, so the two could no longer be updated in one transaction.

### Balances without ledger entries

Storing only the current balance would be simpler. It would leave no record of
how a balance was reached and no way to verify it.

### Event sourcing

Deriving all state from an event log would also provide a full history. It adds
complexity in event versioning, replay and read models that double-entry
bookkeeping in a relational database does not need.

## Consequences

**Benefits**

- One place enforces financial rules.
- Every balance can be explained and recalculated from its entries.
- Reconciliation has a definite reference to compare against.

**Costs**

- Payments cannot complete while the ledger service is unavailable.
- Frequently used accounts may become a point of contention, because their
  balance updates must be serialized.
- The ledger grows continuously, because entries are never removed.
- Other services must request balances from the ledger or accept that their
  copies may be out of date.
