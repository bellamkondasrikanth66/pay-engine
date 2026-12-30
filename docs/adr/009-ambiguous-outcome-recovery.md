# ADR 009: Ambiguous outcome recovery

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

If the ledger does not answer, the money may or may not have moved. Calling the payment
failed could charge a customer for it anyway. Sending a new transfer could charge twice.
The process can also disappear while it waits for the answer.

## Decision

Treat "unknown" as a state of its own, and resolve it by asking the ledger.

- Only answers that the ledger documents as having no effect count as "not posted".
  Everything else is `PENDING_CONFIRMATION`.
- Recovery first looks up the stored reference. If nothing is found, it sends the
  identical request again.
- A posting must match the payment's type, accounts, amount and currency. Otherwise a
  person has to look at it.
- A refusal is final only if no earlier request could still commit, which is assumed after
  a settlement window of two minutes.
- Retries are limited, with exponential backoff and jitter. If the outcome is still unknown
  at the end, the payment goes to `MANUAL_REVIEW`.
- Nothing is reversed automatically.

A worker in each instance performs recovery. Work is claimed in PostgreSQL with
`FOR UPDATE SKIP LOCKED` and an expiring lease, and every change checks the lease's unique
owner ID.

## Alternatives considered

### Sending again without looking first

The ledger's idempotency makes this safe, and it would save a request. The lookup avoids a
financial request when the answer already exists, and it also reveals a posting that does
not match.

### Reversing after a timeout

It would create a second financial movement to undo one that may never have happened, and
the reversal could be lost as well.

### Holding a row lock during processing

A lock would disappear automatically if the process died. But it would keep a database
connection and transaction open during slow HTTP calls, and it would be lost with any
connection problem.

### Electing one worker

A single leader would need no claims. It would be a bottleneck, and it could not prevent a
former leader from finishing late without the same ownership check.

### Kafka or Redis

Delayed messages or distributed locks could drive retries. The database already holds the
state that must be correct, so a second system could only disagree with it.

## Consequences

**Benefits**

- Lost responses and crashes resolve without help and without paying twice.
- The state of every unfinished payment can be seen with a query.

**Costs**

- Polling adds a small constant load and up to five seconds of delay.
- A crash is noticed only when the lease expires, after at most a minute.
- The settlement window is an assumption about how long a request can live. See
  [Known limits](../architecture/payment-recovery.md#known-limits).
- Payments in `MANUAL_REVIEW` need a person, and there is no tool for this yet.
