# ADR 011: Transactional outbox

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

A payment is stored in PostgreSQL and announced in Kafka. The two do not share a transaction.
Whichever is written first, a crash before the second write leaves them different. For
financial events, neither a missing event nor an event about something that was rolled back is
acceptable.

## Decision

Write the event to an outbox table in the transaction of the change. A publisher in each
instance of the service sends stored events to Kafka and marks them after the
acknowledgement. [Transactional outbox](../architecture/transactional-outbox.md) describes
the details.

- Each service has the table in its own database and creates it with its own migration.
- The ledger's database refuses a posting without an event, so a mistake in the code cannot
  leave a posting unannounced.
- Events are claimed one at a time with an expiring lease, as in
  [payment recovery](009-ambiguous-outcome-recovery.md). Kafka is never called while a
  database lock is held.
- An outage is retried forever. An event that Kafka refuses becomes `FAILED` and waits for an
  operator. No event is ever discarded.

### A shared library

Services normally share no code. The outbox is an exception, in the module
`libs/transactional-outbox`. Claims, leases, ordering and producer settings are difficult to
get right, and two copies would drift apart. The module contains no payment or ledger
concepts, and event formats stay with their owners. A test checks that both services' tables
are identical.

## Alternatives considered

### Sending to Kafka inside the transaction

The message cannot be taken back if the commit fails, and Kafka's response time would hold
row locks on balances.

### Sending after the commit

This is simple, but the event is lost if the process stops in between.

### Kafka transactions

They cover several writes to Kafka, but not the commit in PostgreSQL.

### Change data capture, for example with Debezium

It reads the database log and needs no polling. It also needs Kafka Connect and replication
rights in the financial databases, which is a lot of infrastructure for two tables.

### Copying the code into both services

It keeps the services completely independent, but a correction would have to be made twice.

## Consequences

**Benefits**

- A committed change always has its event, and an event always describes a committed change.
- Payments do not depend on Kafka being available.
- The state of publication can be seen with a query.

**Costs**

- An event can be published more than once.
- Polling delays events by up to a second and adds a small constant load.
- The table grows until a clean-up is added.
- A change in the library affects both services, and building one service alone needs Maven's
  `-am` option.
